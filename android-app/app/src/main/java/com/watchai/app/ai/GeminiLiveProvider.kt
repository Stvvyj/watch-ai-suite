package com.watchai.app.ai

import android.util.Base64
import android.util.Log
import com.watchai.app.data.AiProviderType
import com.watchai.app.data.WatchAiConfig
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class GeminiLiveProvider : VoiceAiProvider {

    companion object {
        private const val TAG = "GeminiLiveProvider"
    }

    override val providerType: AiProviderType = AiProviderType.GEMINI

    private val _events = MutableSharedFlow<VoiceAiEvent>(extraBufferCapacity = 128)
    override val events: SharedFlow<VoiceAiEvent> = _events

    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private var webSocket: WebSocket? = null
    private val setupReady = AtomicBoolean(false)

    override fun connect(config: WatchAiConfig) {
        if (config.geminiApiKey.isBlank()) {
            _events.tryEmit(VoiceAiEvent.Error("請先在設定中填入 Gemini API Key"))
            return
        }

        setupReady.set(false)
        val separator = if (config.geminiWsBaseUrl.contains("?")) "&" else "?"
        val url = "${config.geminiWsBaseUrl}${separator}key=${config.geminiApiKey.trim()}"
        val request = Request.Builder().url(url).build()

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                Log.i(TAG, "WebSocket opened, sending setup...")
                _events.tryEmit(VoiceAiEvent.Connected)
                ws.send(buildSetupJson(config))
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleServerMessage(text)
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                handleServerMessage(bytes.utf8())
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                setupReady.set(false)
                val code = response?.code?.let { " (HTTP $it)" } ?: ""
                val msg = "連線失敗$code: ${t.message ?: "未知錯誤"}"
                Log.e(TAG, msg, t)
                _events.tryEmit(VoiceAiEvent.Error(msg))
                _events.tryEmit(VoiceAiEvent.Disconnected(msg))
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                setupReady.set(false)
                ws.close(1000, null)
                _events.tryEmit(VoiceAiEvent.Disconnected("連線關閉 ($code) $reason"))
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                setupReady.set(false)
                _events.tryEmit(VoiceAiEvent.Disconnected("已斷線 ($code)"))
            }
        })
    }

    private fun buildSetupJson(config: WatchAiConfig): String {
        val modelName = config.geminiModel.trim().let {
            if (it.startsWith("models/")) it else "models/$it"
        }

        val voiceConfig = JSONObject().put(
            "prebuiltVoiceConfig",
            JSONObject().put("voiceName", config.geminiVoice.ifBlank { "Aoede" })
        )

        val generationConfig = JSONObject()
            .put("responseModalities", JSONArray().put("AUDIO"))
            .put("speechConfig", JSONObject().put("voiceConfig", voiceConfig))

        val setup = JSONObject()
            .put("model", modelName)
            .put("generationConfig", generationConfig)
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())

        if (config.systemPrompt.isNotBlank()) {
            setup.put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", config.systemPrompt))
                )
            )
        }

        return JSONObject().put("setup", setup).toString()
    }

    private fun handleServerMessage(rawJson: String) {
        try {
            val json = JSONObject(rawJson)

            if (json.has("setupComplete")) {
                Log.i(TAG, "Gemini Live setupComplete!")
                setupReady.set(true)
                _events.tryEmit(VoiceAiEvent.Ready)
                return
            }

            val serverContent = json.optJSONObject("serverContent") ?: return

            if (serverContent.optBoolean("interrupted", false)) {
                _events.tryEmit(VoiceAiEvent.Interrupted)
            }

            val inputTranscript = serverContent.optJSONObject("inputTranscription")?.optString("text", "")
            if (!inputTranscript.isNullOrBlank()) {
                _events.tryEmit(VoiceAiEvent.UserTranscript(inputTranscript))
            }

            val outputTranscript = serverContent.optJSONObject("outputTranscription")?.optString("text", "")
            if (!outputTranscript.isNullOrBlank()) {
                _events.tryEmit(VoiceAiEvent.AiTranscript(outputTranscript))
            }

            val modelTurn = serverContent.optJSONObject("modelTurn")
            val parts = modelTurn?.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    val inlineData = part.optJSONObject("inlineData")
                    if (inlineData != null) {
                        val mime = inlineData.optString("mimeType", "")
                        val b64 = inlineData.optString("data", "")
                        if (mime.startsWith("audio/pcm") && b64.isNotEmpty()) {
                            val pcm = Base64.decode(b64, Base64.DEFAULT)
                            _events.tryEmit(VoiceAiEvent.AudioOutputPcm24k(pcm))
                        }
                    }
                    val textPart = part.optString("text", "")
                    if (textPart.isNotBlank()) {
                        _events.tryEmit(VoiceAiEvent.AiTranscript(textPart))
                    }
                }
            }

            if (serverContent.optBoolean("turnComplete", false)) {
                _events.tryEmit(VoiceAiEvent.TurnComplete)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse server message: ${e.message}")
        }
    }

    override fun sendAudioPcm16k(pcmBytes: ByteArray) {
        if (!setupReady.get()) return
        val ws = webSocket ?: return
        val b64 = Base64.encodeToString(pcmBytes, Base64.NO_WRAP)
        val msg = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "audio",
                JSONObject()
                    .put("mimeType", "audio/pcm;rate=16000")
                    .put("data", b64)
            )
        )
        ws.send(msg.toString())
    }

    override fun sendTextPrompt(text: String) {
        if (!setupReady.get()) return
        val ws = webSocket ?: return
        val msg = JSONObject().put(
            "realtimeInput",
            JSONObject().put("text", text)
        )
        ws.send(msg.toString())
    }

    override fun disconnect() {
        setupReady.set(false)
        try {
            webSocket?.close(1000, "User ended call")
        } catch (_: Exception) {}
        webSocket = null
    }
}
