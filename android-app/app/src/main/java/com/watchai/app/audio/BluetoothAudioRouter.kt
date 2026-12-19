package com.watchai.app.audio

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

class BluetoothAudioRouter(private val context: Context) {

    companion object {
        private const val TAG = "BluetoothAudioRouter"
        const val INPUT_SAMPLE_RATE = 16000
        const val OUTPUT_SAMPLE_RATE = 24000
        private const val CAPTURE_CHUNK_BYTES = 1280
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val bluetoothAdapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    @Volatile
    private var headsetProxy: BluetoothHeadset? = null
    private var activeVoiceRecDevice: BluetoothDevice? = null

    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var scoReceiver: BroadcastReceiver? = null

    private var setupJob: Job? = null
    private var recordJob: Job? = null
    private var playJob: Job? = null
    private val playbackQueue = LinkedBlockingQueue<ByteArray>(200)
    private val running = AtomicBoolean(false)
    private val scoConnected = AtomicBoolean(false)
    private var previousAudioMode: Int = AudioManager.MODE_NORMAL

    var activeBluetoothDeviceName: String = "正在掃描藍牙裝置..."
        private set

    init {
        bindHeadsetProxy()
    }

    @SuppressLint("MissingPermission")
    private fun bindHeadsetProxy() {
        try {
            bluetoothAdapter?.getProfileProxy(
                context,
                object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
                        if (profile == BluetoothProfile.HEADSET) {
                            headsetProxy = proxy as? BluetoothHeadset
                            Log.i(TAG, "BluetoothHeadset proxy connected")
                        }
                    }

                    override fun onServiceDisconnected(profile: Int) {
                        if (profile == BluetoothProfile.HEADSET) {
                            headsetProxy = null
                        }
                    }
                },
                BluetoothProfile.HEADSET
            )
        } catch (e: Exception) {
            Log.w(TAG, "bindHeadsetProxy failed: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun findConnectedHfpWatch(): BluetoothDevice? {
        val list = try {
            headsetProxy?.connectedDevices.orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        return list.firstOrNull {
            val n = it.name ?: ""
            n.contains("GTR", ignoreCase = true) || n.contains("Amazfit", ignoreCase = true)
        } ?: list.firstOrNull()
    }

    fun findBluetoothWatchCommDevice(): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val devices = audioManager.availableCommunicationDevices
            val sco = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            if (sco != null) return sco
            val ble = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
            if (ble != null) return ble
        }
        return null
    }

    private fun findBluetoothOutputDevice(): AudioDeviceInfo? {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            ?: outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
    }

    private fun findBluetoothInputDevice(): AudioDeviceInfo? {
        val inputs = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        return inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            ?: inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
    }

    @SuppressLint("MissingPermission")
    fun getAvailableBluetoothName(): String {
        val hfp = findConnectedHfpWatch()
        if (hfp != null) {
            val name = try { hfp.name } catch (_: Exception) { null } ?: hfp.address
            return "$name (HFP 已連線)"
        }
        val dev = findBluetoothWatchCommDevice() ?: findBluetoothOutputDevice()
        if (dev != null) {
            val typeTag = if (dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) "SCO" else "BLE"
            val name = dev.productName?.toString()?.takeIf { it.isNotBlank() } ?: "藍牙通話裝置"
            return "$name ($typeTag)"
        }
        val a2dp = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
        if (a2dp != null) {
            return "${a2dp.productName} (僅媒體音訊)"
        }
        return "未偵測到 HFP 裝置"
    }

    @SuppressLint("MissingPermission")
    private fun buildDiagnosticSummary(): String {
        val hfpNames = try {
            headsetProxy?.connectedDevices?.joinToString { "${it.name}(audio=${headsetProxy?.isAudioConnected(it)})" }
        } catch (e: Exception) {
            "err:${e.message}"
        } ?: "proxy=null"

        val commNames = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audioManager.availableCommunicationDevices.joinToString { "${it.productName}[t=${it.type}]" }
        } else "api<31"

        val outNames = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
            .joinToString { "${it.productName}[t=${it.type}]" }
            .ifBlank { "none" }

        return "診斷 HFP=[$hfpNames] | Comm=[$commNames] | BtOut=[$outNames]"
    }

    @SuppressLint("MissingPermission")
    fun start(
        scope: CoroutineScope,
        preferBluetooth: Boolean,
        onAudioCaptured: (ByteArray) -> Unit,
        onStatusMessage: (String) -> Unit
    ) {
        if (running.getAndSet(true)) return
        scoConnected.set(false)

        setupJob = scope.launch(Dispatchers.IO) {
            requestVoiceAudioFocus()

            previousAudioMode = audioManager.mode
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            audioManager.isSpeakerphoneOn = false

            onStatusMessage(buildDiagnosticSummary())

            var btOut: AudioDeviceInfo? = null
            var btIn: AudioDeviceInfo? = null

            if (preferBluetooth) {
                registerScoReceiver()
                val routed = routeToBluetoothAndWait(onStatusMessage)
                if (routed) {
                    btOut = findBluetoothOutputDevice()
                    btIn = findBluetoothInputDevice()
                }
            } else {
                activeBluetoothDeviceName = "手機麥克風 / 擴音"
                audioManager.isSpeakerphoneOn = true
                onStatusMessage("音訊路由：手機本機")
            }

            if (!running.get()) return@launch

            // 1. Setup AudioRecord (16kHz, 16-bit mono PCM)
            val minRecBuf = AudioRecord.getMinBufferSize(
                INPUT_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(CAPTURE_CHUNK_BYTES * 4)

            val record = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                INPUT_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minRecBuf
            )

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "AudioRecord failed to initialize")
                onStatusMessage("麥克風初始化失敗，請確認錄音權限")
                stop()
                return@launch
            }

            if (btIn != null) {
                record.preferredDevice = btIn
            }

            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(record.audioSessionId)?.apply {
                    enabled = true
                }
            }
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(record.audioSessionId)?.apply {
                    enabled = true
                }
            }

            audioRecord = record
            record.startRecording()

            // 2. Setup AudioTrack (24kHz, 16-bit mono PCM)
            val minPlayBuf = AudioTrack.getMinBufferSize(
                OUTPUT_SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(OUTPUT_SAMPLE_RATE / 5 * 2)

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(OUTPUT_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minPlayBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            if (btOut != null) {
                track.preferredDevice = btOut
            }

            audioTrack = track
            track.play()

            recordJob = launch(Dispatchers.IO) {
                val buffer = ByteArray(CAPTURE_CHUNK_BYTES)
                while (isActive && running.get()) {
                    val read = record.read(buffer, 0, buffer.size)
                    if (read > 0) {
                        val chunk = if (read == buffer.size) buffer.copyOf() else buffer.copyOf(read)
                        onAudioCaptured(chunk)
                    }
                }
            }

            playJob = launch(Dispatchers.IO) {
                while (isActive && running.get()) {
                    try {
                        val data = playbackQueue.take()
                        if (running.get() && data.isNotEmpty()) {
                            track.write(data, 0, data.size)
                        }
                    } catch (_: InterruptedException) {
                        break
                    } catch (e: Exception) {
                        Log.w(TAG, "AudioTrack write error: ${e.message}")
                    }
                }
            }
        }
    }

    private fun requestVoiceAudioFocus() {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { }
            .build()
        audioFocusRequest = req
        audioManager.requestAudioFocus(req)
    }

    @Suppress("DEPRECATION")
    private fun registerScoReceiver() {
        if (scoReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val state = intent?.getIntExtra(
                    AudioManager.EXTRA_SCO_AUDIO_STATE,
                    AudioManager.SCO_AUDIO_STATE_DISCONNECTED
                ) ?: return
                if (state == AudioManager.SCO_AUDIO_STATE_CONNECTED) {
                    scoConnected.set(true)
                }
            }
        }
        scoReceiver = receiver
        val filter = IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private suspend fun routeToBluetoothAndWait(onStatusMessage: (String) -> Unit): Boolean {
        // Strategy 1: Force HFP SCO open via BluetoothHeadset.startVoiceRecognition (works on watches hidden from availableCommunicationDevices!)
        val hfpWatch = findConnectedHfpWatch()
        if (hfpWatch != null) {
            try {
                val vrStarted = headsetProxy?.startVoiceRecognition(hfpWatch) == true
                if (vrStarted) {
                    activeVoiceRecDevice = hfpWatch
                    onStatusMessage("已透過 HFP VoiceRecognition 喚醒手錶：${hfpWatch.name}")
                }
            } catch (e: Exception) {
                onStatusMessage("HFP VoiceRecognition 失敗：${e.message}")
            }
        }

        // Strategy 2: Modern Android 12+ setCommunicationDevice
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val btDevice = findBluetoothWatchCommDevice()
            if (btDevice != null) {
                audioManager.setCommunicationDevice(btDevice)
            }
        }

        // Strategy 3: Legacy startBluetoothSco fallback
        try {
            audioManager.startBluetoothSco()
            audioManager.isBluetoothScoOn = true
        } catch (_: Exception) {}

        // Wait up to 2.5s for SCO or HFP audio link to become active
        repeat(25) {
            if (!running.get()) return false
            val hfpAudioOn = hfpWatch != null && try {
                headsetProxy?.isAudioConnected(hfpWatch) == true
            } catch (_: Exception) { false }

            val modernActive = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val cur = audioManager.communicationDevice
                cur?.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    cur?.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            } else false

            if (hfpAudioOn || scoConnected.get() || modernActive) {
                activeBluetoothDeviceName = getAvailableBluetoothName()
                onStatusMessage("已接通手錶麥克風與喇叭：$activeBluetoothDeviceName")
                return true
            }
            delay(100)
        }

        activeBluetoothDeviceName = getAvailableBluetoothName()
        onStatusMessage("等待手錶 SCO 逾時（目前：${activeBluetoothDeviceName}）")
        return findBluetoothOutputDevice() != null
    }

    fun enqueuePlaybackPcm24k(pcmBytes: ByteArray) {
        if (!running.get()) return
        if (!playbackQueue.offer(pcmBytes)) {
            playbackQueue.poll()
            playbackQueue.offer(pcmBytes)
        }
    }

    fun flushPlayback() {
        playbackQueue.clear()
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.play()
        } catch (_: Exception) {}
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun stop() {
        if (!running.getAndSet(false)) return

        setupJob?.cancel()
        recordJob?.cancel()
        playJob?.cancel()
        playbackQueue.clear()

        activeVoiceRecDevice?.let { dev ->
            try {
                headsetProxy?.stopVoiceRecognition(dev)
            } catch (_: Exception) {}
        }
        activeVoiceRecDevice = null

        scoReceiver?.let {
            try {
                context.unregisterReceiver(it)
            } catch (_: Exception) {}
        }
        scoReceiver = null

        try { echoCanceler?.release() } catch (_: Exception) {}
        echoCanceler = null

        try { noiseSuppressor?.release() } catch (_: Exception) {}
        noiseSuppressor = null

        try {
            audioRecord?.stop()
            audioRecord?.release()
        } catch (_: Exception) {}
        audioRecord = null

        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Exception) {}
        audioTrack = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try { audioManager.clearCommunicationDevice() } catch (_: Exception) {}
        }
        try {
            audioManager.isBluetoothScoOn = false
            audioManager.stopBluetoothSco()
        } catch (_: Exception) {}

        audioFocusRequest?.let {
            try { audioManager.abandonAudioFocusRequest(it) } catch (_: Exception) {}
        }
        audioFocusRequest = null

        audioManager.mode = previousAudioMode
    }
}
