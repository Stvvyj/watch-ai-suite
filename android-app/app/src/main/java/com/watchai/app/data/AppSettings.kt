package com.watchai.app.data

import android.content.Context
import android.content.SharedPreferences

enum class AiProviderType(val id: String, val displayName: String, val subtitle: String) {
    GEMINI("gemini", "Gemini Live", "Google 原生即時語音 (WebSocket)"),
    GROK("grok", "Grok Voice", "xAI 即時語音 / 對話管線"),
    CLAUDE("claude", "Claude", "Anthropic 語音管線 (STT→LLM→TTS)"),
    MUSE("muse", "Muse / 自訂", "OpenAI 相容端點管線");

    companion object {
        fun fromId(id: String?): AiProviderType =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: GEMINI
    }
}

data class WatchAiConfig(
    val activeProvider: AiProviderType = AiProviderType.GEMINI,
    val geminiApiKey: String = "",
    val geminiModel: String = "models/gemini-live-1",
    val geminiVoice: String = "Aoede",
    val geminiWsBaseUrl: String = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent",
    val grokApiKey: String = "",
    val grokModel: String = "grok-3-mini",
    val claudeApiKey: String = "",
    val claudeModel: String = "claude-sonnet-4-20250514",
    val museApiKey: String = "",
    val museBaseUrl: String = "https://api.openai.com/v1/chat/completions",
    val museModel: String = "muse-default",
    val systemPrompt: String = "你是一位透過智慧手錶與使用者語音通話的 AI 助理。請用自然、簡潔、口語化的繁體中文回答，每次回覆盡量控制在 2 到 4 句話以內，方便在手錶上聆聽。",
    val preferBluetoothWatch: Boolean = true,
    val useTelecomVirtualCall: Boolean = false,
    val interceptDialNumber: String = "*999",
    val bridgePort: Int = 8765
)

class SettingsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("watch_ai_prefs", Context.MODE_PRIVATE)

    fun load(): WatchAiConfig = WatchAiConfig(
        activeProvider = AiProviderType.fromId(prefs.getString("activeProvider", "gemini")),
        geminiApiKey = prefs.getString("geminiApiKey", "") ?: "",
        geminiModel = prefs.getString("geminiModel", "models/gemini-live-1") ?: "models/gemini-live-1",
        geminiVoice = prefs.getString("geminiVoice", "Aoede") ?: "Aoede",
        geminiWsBaseUrl = prefs.getString(
            "geminiWsBaseUrl",
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        ) ?: "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent",
        grokApiKey = prefs.getString("grokApiKey", "") ?: "",
        grokModel = prefs.getString("grokModel", "grok-3-mini") ?: "grok-3-mini",
        claudeApiKey = prefs.getString("claudeApiKey", "") ?: "",
        claudeModel = prefs.getString("claudeModel", "claude-sonnet-4-20250514") ?: "claude-sonnet-4-20250514",
        museApiKey = prefs.getString("museApiKey", "") ?: "",
        museBaseUrl = prefs.getString("museBaseUrl", "https://api.openai.com/v1/chat/completions")
            ?: "https://api.openai.com/v1/chat/completions",
        museModel = prefs.getString("museModel", "muse-default") ?: "muse-default",
        systemPrompt = prefs.getString(
            "systemPrompt",
            "你是一位透過智慧手錶與使用者語音通話的 AI 助理。請用自然、簡潔、口語化的繁體中文回答，每次回覆盡量控制在 2 到 4 句話以內，方便在手錶上聆聽。"
        ) ?: "",
        preferBluetoothWatch = prefs.getBoolean("preferBluetoothWatch", true),
        useTelecomVirtualCall = prefs.getBoolean("useTelecomVirtualCall", false),
        interceptDialNumber = prefs.getString("interceptDialNumber", "*999") ?: "*999",
        bridgePort = prefs.getInt("bridgePort", 8765)
    )

    fun save(config: WatchAiConfig) {
        prefs.edit()
            .putString("activeProvider", config.activeProvider.id)
            .putString("geminiApiKey", config.geminiApiKey.trim())
            .putString("geminiModel", config.geminiModel.trim())
            .putString("geminiVoice", config.geminiVoice.trim())
            .putString("geminiWsBaseUrl", config.geminiWsBaseUrl.trim())
            .putString("grokApiKey", config.grokApiKey.trim())
            .putString("grokModel", config.grokModel.trim())
            .putString("claudeApiKey", config.claudeApiKey.trim())
            .putString("claudeModel", config.claudeModel.trim())
            .putString("museApiKey", config.museApiKey.trim())
            .putString("museBaseUrl", config.museBaseUrl.trim())
            .putString("museModel", config.museModel.trim())
            .putString("systemPrompt", config.systemPrompt)
            .putBoolean("preferBluetoothWatch", config.preferBluetoothWatch)
            .putBoolean("useTelecomVirtualCall", config.useTelecomVirtualCall)
            .putString("interceptDialNumber", config.interceptDialNumber.trim())
            .putInt("bridgePort", config.bridgePort)
            .apply()
    }
}
