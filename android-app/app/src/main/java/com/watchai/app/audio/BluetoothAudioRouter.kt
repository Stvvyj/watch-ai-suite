package com.watchai.app.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

class BluetoothAudioRouter(private val context: Context) {

    companion object {
        private const val TAG = "BluetoothAudioRouter"
        const val INPUT_SAMPLE_RATE = 16000
        const val OUTPUT_SAMPLE_RATE = 24000
        // 40ms of 16kHz 16-bit mono PCM = 1280 bytes
        private const val CAPTURE_CHUNK_BYTES = 1280
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null

    private var recordJob: Job? = null
    private var playJob: Job? = null
    private val playbackQueue = LinkedBlockingQueue<ByteArray>(200)
    private val running = AtomicBoolean(false)
    private var previousAudioMode: Int = AudioManager.MODE_NORMAL

    var activeBluetoothDeviceName: String = "未偵測到藍牙通話裝置"
        private set

    fun findBluetoothWatchDevice(): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val devices = audioManager.availableCommunicationDevices
            // Prefer Bluetooth SCO (Amazfit GTR 3 Pro HFP)
            val sco = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
            if (sco != null) return sco
            val ble = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
            if (ble != null) return ble
        }
        return null
    }

    fun getAvailableBluetoothName(): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val dev = findBluetoothWatchDevice()
            if (dev != null) {
                return dev.productName?.toString()?.takeIf { it.isNotBlank() } ?: "藍牙通話裝置 (SCO)"
            }
        }
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val bt = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
        }
        return bt?.productName?.toString()?.takeIf { it.isNotBlank() } ?: "未偵測到藍牙通話裝置"
    }

    @SuppressLint("MissingPermission")
    fun start(
        scope: CoroutineScope,
        preferBluetooth: Boolean,
        onAudioCaptured: (ByteArray) -> Unit,
        onStatusMessage: (String) -> Unit
    ) {
        if (running.getAndSet(true)) return

        previousAudioMode = audioManager.mode
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION

        if (preferBluetooth) {
            routeToBluetooth(onStatusMessage)
        } else {
            activeBluetoothDeviceName = "手機麥克風 / 擴音"
            onStatusMessage("音訊路由：手機本機")
        }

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
            return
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
        ).coerceAtLeast(OUTPUT_SAMPLE_RATE / 5 * 2) // ~200ms buffer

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

        audioTrack = track
        track.play()

        // Capture loop
        recordJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(CAPTURE_CHUNK_BYTES)
            while (isActive && running.get()) {
                val read = record.read(buffer, 0, buffer.size)
                if (read > 0) {
                    val chunk = if (read == buffer.size) buffer.copyOf() else buffer.copyOf(read)
                    onAudioCaptured(chunk)
                }
            }
        }

        // Playback loop
        playJob = scope.launch(Dispatchers.IO) {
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

    @Suppress("DEPRECATION")
    private fun routeToBluetooth(onStatusMessage: (String) -> Unit) {
        var routed = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val btDevice = findBluetoothWatchDevice()
            if (btDevice != null) {
                val ok = audioManager.setCommunicationDevice(btDevice)
                if (ok) {
                    activeBluetoothDeviceName = btDevice.productName?.toString()?.takeIf { it.isNotBlank() }
                        ?: "藍牙手錶 (SCO)"
                    onStatusMessage("已接通藍牙通話通道：$activeBluetoothDeviceName")
                    routed = true
                }
            }
        }
        if (!routed) {
            try {
                audioManager.startBluetoothSco()
                audioManager.isBluetoothScoOn = true
                activeBluetoothDeviceName = getAvailableBluetoothName()
                onStatusMessage("已嘗試啟用傳統藍牙 SCO：$activeBluetoothDeviceName")
            } catch (e: Exception) {
                Log.w(TAG, "Legacy SCO fallback failed: ${e.message}")
                activeBluetoothDeviceName = "手機麥克風 (未連線藍牙通話)"
                onStatusMessage("找不到藍牙通話裝置，改用手機收音")
            }
        }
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
        } catch (_: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    fun stop() {
        if (!running.getAndSet(false)) return

        recordJob?.cancel()
        playJob?.cancel()
        playbackQueue.clear()

        try {
            echoCanceler?.release()
        } catch (_: Exception) {}
        echoCanceler = null

        try {
            noiseSuppressor?.release()
        } catch (_: Exception) {}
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
            try {
                audioManager.clearCommunicationDevice()
            } catch (_: Exception) {}
        }
        try {
            audioManager.isBluetoothScoOn = false
            audioManager.stopBluetoothSco()
        } catch (_: Exception) {}

        audioManager.mode = previousAudioMode
    }
}
