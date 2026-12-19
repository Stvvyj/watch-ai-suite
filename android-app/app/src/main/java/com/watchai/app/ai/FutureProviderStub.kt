package com.watchai.app.ai

import com.watchai.app.data.AiProviderType
import com.watchai.app.data.WatchAiConfig
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Modular placeholder for upcoming Grok Voice, Claude, and Muse providers.
 * The provider selection, settings persistence, and watch-side switching are already wired.
 */
class FutureProviderStub(
    override val providerType: AiProviderType
) : VoiceAiProvider {

    private val _events = MutableSharedFlow<VoiceAiEvent>(extraBufferCapacity = 16)
    override val events: SharedFlow<VoiceAiEvent> = _events

    override fun connect(config: WatchAiConfig) {
        _events.tryEmit(
            VoiceAiEvent.Error(
                "${providerType.displayName} 模組介面已預留！目前第一版請先切換至 Gemini Live 進行即時語音通話。"
            )
        )
    }

    override fun sendAudioPcm16k(pcmBytes: ByteArray) = Unit
    override fun sendTextPrompt(text: String) = Unit
    override fun disconnect() = Unit
}
