package com.watchai.app.ai

import com.watchai.app.data.AiProviderType
import com.watchai.app.data.WatchAiConfig
import kotlinx.coroutines.flow.SharedFlow

sealed class VoiceAiEvent {
    data object Connected : VoiceAiEvent()
    data object Ready : VoiceAiEvent()
    data class AudioOutputPcm24k(val pcmBytes: ByteArray) : VoiceAiEvent()
    data object Interrupted : VoiceAiEvent()
    data class UserTranscript(val text: String) : VoiceAiEvent()
    data class AiTranscript(val text: String) : VoiceAiEvent()
    data object TurnComplete : VoiceAiEvent()
    data class Error(val message: String) : VoiceAiEvent()
    data class Disconnected(val reason: String) : VoiceAiEvent()
}

/**
 * Pluggable AI voice provider interface.
 * Implement this interface to add native realtime voice providers (Gemini Live, Grok Voice)
 * or STT -> LLM -> TTS pipeline providers (Claude, Muse, custom OpenAI-compatible APIs).
 */
interface VoiceAiProvider {
    val providerType: AiProviderType
    val events: SharedFlow<VoiceAiEvent>

    fun connect(config: WatchAiConfig)
    fun sendAudioPcm16k(pcmBytes: ByteArray)
    fun sendTextPrompt(text: String)
    fun disconnect()
}

object VoiceAiProviderFactory {
    fun create(type: AiProviderType): VoiceAiProvider {
        return when (type) {
            AiProviderType.GEMINI -> GeminiLiveProvider()
            AiProviderType.GROK -> FutureProviderStub(AiProviderType.GROK)
            AiProviderType.CLAUDE -> FutureProviderStub(AiProviderType.CLAUDE)
            AiProviderType.MUSE -> FutureProviderStub(AiProviderType.MUSE)
        }
    }
}
