package com.watchai.app.call

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.watchai.app.MainActivity
import com.watchai.app.R
import com.watchai.app.ai.VoiceAiEvent
import com.watchai.app.ai.VoiceAiProvider
import com.watchai.app.ai.VoiceAiProviderFactory
import com.watchai.app.audio.BluetoothAudioRouter
import com.watchai.app.bridge.LocalBridgeServer
import com.watchai.app.data.AiProviderType
import com.watchai.app.data.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject

class WatchAiSessionService : Service() {

    companion object {
        private const val CHANNEL_ID = "watch_ai_call_channel"
        private const val NOTIFICATION_ID = 1001

        private const val ACTION_START_BRIDGE = "com.watchai.app.ACTION_START_BRIDGE"
        private const val ACTION_START_CALL = "com.watchai.app.ACTION_START_CALL"
        private const val ACTION_STOP_CALL = "com.watchai.app.ACTION_STOP_CALL"
        private const val ACTION_TOGGLE_CALL = "com.watchai.app.ACTION_TOGGLE_CALL"
        private const val ACTION_STOP_ALL = "com.watchai.app.ACTION_STOP_ALL"

        fun startBridge(context: Context) {
            val intent = Intent(context, WatchAiSessionService::class.java).setAction(ACTION_START_BRIDGE)
            ContextCompat.startForegroundService(context, intent)
        }

        fun startCall(context: Context) {
            val intent = Intent(context, WatchAiSessionService::class.java).setAction(ACTION_START_CALL)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopCall(context: Context) {
            val intent = Intent(context, WatchAiSessionService::class.java).setAction(ACTION_STOP_CALL)
            context.startService(intent)
        }

        fun toggleCall(context: Context) {
            val intent = Intent(context, WatchAiSessionService::class.java).setAction(ACTION_TOGGLE_CALL)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopServiceAll(context: Context) {
            val intent = Intent(context, WatchAiSessionService::class.java).setAction(ACTION_STOP_ALL)
            context.startService(intent)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var settingsStore: SettingsStore
    private lateinit var audioRouter: BluetoothAudioRouter
    private var bridgeServer: LocalBridgeServer? = null
    private var provider: VoiceAiProvider? = null
    private var providerEventsJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val aiTranscriptBuffer = StringBuilder()

    override fun onCreate() {
        super.onCreate()
        settingsStore = SettingsStore(this)
        audioRouter = BluetoothAudioRouter(this)
        createNotificationChannel()
        startForegroundCompat(isCallActive = false)
        ensureBridgeStarted()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureBridgeStarted()
        when (intent?.action) {
            ACTION_START_BRIDGE -> {
                refreshIdleMetadata()
            }
            ACTION_START_CALL -> startVoiceSession()
            ACTION_STOP_CALL -> stopVoiceSession()
            ACTION_TOGGLE_CALL -> {
                if (SessionStateHolder.state.value.isCallActive) {
                    stopVoiceSession()
                } else {
                    startVoiceSession()
                }
            }
            ACTION_STOP_ALL -> {
                stopVoiceSession()
                bridgeServer?.stop()
                SessionStateHolder.update {
                    it.copy(bridgeRunning = false, statusDetail = "背景橋接已停止")
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun ensureBridgeStarted() {
        if (bridgeServer != null) return
        val config = settingsStore.load()
        bridgeServer = LocalBridgeServer(
            port = config.bridgePort,
            onStartCall = { serviceScope.launch { startVoiceSession() } },
            onStopCall = { serviceScope.launch { stopVoiceSession() } },
            onToggleCall = {
                serviceScope.launch {
                    if (SessionStateHolder.state.value.isCallActive) stopVoiceSession()
                    else startVoiceSession()
                }
            },
            onSwitchProvider = { requested ->
                serviceScope.launch { switchProvider(requested) }
            },
            getStatusJson = { buildStatusJson() }
        ).also { it.start(serviceScope) }

        SessionStateHolder.update {
            it.copy(
                bridgeRunning = true,
                activeProvider = config.activeProvider,
                activeModel = config.geminiModel,
                btDeviceName = audioRouter.getAvailableBluetoothName(),
                statusDetail = "手錶橋接服務運行中 (127.0.0.1:${config.bridgePort})"
            )
        }
        SessionStateHolder.appendLog("本地手錶橋接已啟動 (port ${config.bridgePort})")
    }

    private fun refreshIdleMetadata() {
        val config = settingsStore.load()
        SessionStateHolder.update {
            it.copy(
                bridgeRunning = true,
                activeProvider = config.activeProvider,
                activeModel = config.geminiModel,
                btDeviceName = audioRouter.getAvailableBluetoothName()
            )
        }
    }

    private fun switchProvider(requestedId: String?) {
        val current = settingsStore.load()
        val next = if (requestedId != null) {
            AiProviderType.fromId(requestedId)
        } else {
            val all = AiProviderType.entries
            all[(all.indexOf(current.activeProvider) + 1) % all.size]
        }
        settingsStore.save(current.copy(activeProvider = next))
        SessionStateHolder.update { it.copy(activeProvider = next) }
        SessionStateHolder.appendLog("已切換 AI 引擎：${next.displayName}")
    }

    private fun startVoiceSession() {
        if (SessionStateHolder.state.value.isCallActive) return

        val config = settingsStore.load()
        aiTranscriptBuffer.clear()
        startForegroundCompat(isCallActive = true)
        acquireWakeLock()

        SessionStateHolder.update {
            it.copy(
                phase = CallPhase.CONNECTING,
                activeProvider = config.activeProvider,
                activeModel = config.geminiModel,
                statusDetail = "正在連線 ${config.activeProvider.displayName}...",
                lastUserText = "",
                lastAiText = ""
            )
        }
        SessionStateHolder.appendLog("開始語音通話 (${config.activeProvider.displayName})")

        if (config.useTelecomVirtualCall) {
            WatchAiConnectionService.placeVirtualCall(this)
        }

        val activeProvider = VoiceAiProviderFactory.create(config.activeProvider)
        provider = activeProvider

        providerEventsJob?.cancel()
        providerEventsJob = serviceScope.launch {
            activeProvider.events.collect { event ->
                when (event) {
                    is VoiceAiEvent.Connected -> {
                        SessionStateHolder.appendLog("WebSocket 已連線，初始化語音工作階段...")
                    }
                    is VoiceAiEvent.Ready -> {
                        SessionStateHolder.update {
                            it.copy(
                                phase = CallPhase.LISTENING,
                                statusDetail = "已連線，請直接對著手錶說話"
                            )
                        }
                        SessionStateHolder.appendLog("AI 就緒！開啟藍牙通話麥克風與喇叭")
                        updateNotification("AI 語音通話中 (${config.activeProvider.displayName})")

                        audioRouter.start(
                            scope = serviceScope,
                            preferBluetooth = config.preferBluetoothWatch,
                            onAudioCaptured = { pcm16k ->
                                activeProvider.sendAudioPcm16k(pcm16k)
                            },
                            onStatusMessage = { msg ->
                                SessionStateHolder.update {
                                    it.copy(
                                        btDeviceName = audioRouter.activeBluetoothDeviceName,
                                        statusDetail = msg
                                    )
                                }
                                SessionStateHolder.appendLog(msg)
                            }
                        )
                    }
                    is VoiceAiEvent.AudioOutputPcm24k -> {
                        if (SessionStateHolder.state.value.phase != CallPhase.SPEAKING) {
                            SessionStateHolder.update {
                                it.copy(phase = CallPhase.SPEAKING, statusDetail = "AI 回覆中...")
                            }
                        }
                        audioRouter.enqueuePlaybackPcm24k(event.pcmBytes)
                    }
                    is VoiceAiEvent.Interrupted -> {
                        audioRouter.flushPlayback()
                        aiTranscriptBuffer.clear()
                        SessionStateHolder.update {
                            it.copy(phase = CallPhase.LISTENING, statusDetail = "已打斷，聆聽中...")
                        }
                    }
                    is VoiceAiEvent.UserTranscript -> {
                        SessionStateHolder.update { it.copy(lastUserText = event.text) }
                    }
                    is VoiceAiEvent.AiTranscript -> {
                        aiTranscriptBuffer.append(event.text)
                        val latest = aiTranscriptBuffer.toString().takeLast(220)
                        SessionStateHolder.update { it.copy(lastAiText = latest) }
                    }
                    is VoiceAiEvent.TurnComplete -> {
                        aiTranscriptBuffer.clear()
                        SessionStateHolder.update {
                            it.copy(phase = CallPhase.LISTENING, statusDetail = "聆聽中，請繼續說話")
                        }
                    }
                    is VoiceAiEvent.Error -> {
                        SessionStateHolder.appendLog("錯誤：${event.message}")
                        SessionStateHolder.update {
                            it.copy(phase = CallPhase.ERROR, statusDetail = event.message)
                        }
                        cleanupCallResources()
                    }
                    is VoiceAiEvent.Disconnected -> {
                        SessionStateHolder.appendLog(event.reason)
                        if (SessionStateHolder.state.value.isCallActive) {
                            cleanupCallResources()
                            SessionStateHolder.update {
                                it.copy(phase = CallPhase.IDLE, statusDetail = event.reason)
                            }
                        }
                    }
                }
            }
        }

        activeProvider.connect(config)
    }

    private fun stopVoiceSession() {
        cleanupCallResources()
        SessionStateHolder.update {
            it.copy(
                phase = CallPhase.IDLE,
                statusDetail = "通話已結束（手錶橋接待機中）"
            )
        }
        SessionStateHolder.appendLog("已結束 AI 語音通話")
        updateNotification("WatchAI 待命（手錶可隨時喚醒）")
    }

    private fun cleanupCallResources() {
        providerEventsJob?.cancel()
        providerEventsJob = null
        provider?.disconnect()
        provider = null
        audioRouter.stop()
        WatchAiConnectionService.endVirtualCall()
        releaseWakeLock()
    }

    private fun buildStatusJson(): JSONObject {
        val s = SessionStateHolder.state.value
        val ota = com.watchai.app.data.OtaUpdateManager.state.value
        val displayTranscript = when {
            s.phase == CallPhase.SPEAKING && s.lastAiText.isNotBlank() -> s.lastAiText
            s.lastAiText.isNotBlank() -> s.lastAiText
            s.lastUserText.isNotBlank() -> "你：${s.lastUserText}"
            else -> s.statusDetail
        }
        val (ringColor, dotColor) = when (s.phase) {
            CallPhase.LISTENING -> 0x22c55e to 0x064e3b
            CallPhase.SPEAKING -> 0xa855f7 to 0x3b0764
            CallPhase.CONNECTING -> 0xf59e0b to 0x451a03
            CallPhase.ERROR -> 0xef4444 to 0x450a0a
            CallPhase.IDLE -> 0x1e293b to 0x111a2e
        }
        return JSONObject()
            .put("state", s.phase.code)
            .put("label", s.phase.label)
            .put("active", s.isCallActive)
            .put("provider", s.activeProvider.displayName)
            .put("providerId", s.activeProvider.id)
            .put("btDevice", s.btDeviceName)
            .put("transcript", displayTranscript)
            .put("btnText", if (s.isCallActive) "掛斷通話" else "開始對話")
            .put("ringColor", ringColor)
            .put("dotColor", dotColor)
            .put("watchUpdate", ota.watchUpdateAvailable)
            .put("latestTag", ota.latestRelease?.tagName ?: "")
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WatchAI::VoiceCallWakeLock").apply {
            acquire(30 * 60 * 1000L) // max 30 min per call
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
        wakeLock = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "WatchAI 手錶語音通話",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopCallIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, WatchAiSessionService::class.java).setAction(ACTION_STOP_CALL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_watch_ai)
            .setContentTitle("WatchAI 語音助手")
            .setContentText(contentText)
            .setOngoing(true)
            .setContentIntent(openIntent)

        if (SessionStateHolder.state.value.isCallActive) {
            builder.addAction(0, "掛斷", stopCallIntent)
        }
        return builder.build()
    }

    private fun startForegroundCompat(isCallActive: Boolean) {
        val text = if (isCallActive) "AI 語音通話進行中..." else "WatchAI 待命（手錶可隨時喚醒）"
        val notification = buildNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val types = if (isCallActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            } else {
                0
            }
            if (types != 0) {
                startForeground(NOTIFICATION_ID, notification, types)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification(text))
    }

    override fun onDestroy() {
        cleanupCallResources()
        bridgeServer?.stop()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
