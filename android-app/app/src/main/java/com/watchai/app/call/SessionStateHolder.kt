package com.watchai.app.call

import com.watchai.app.data.AiProviderType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class CallPhase(val code: String, val label: String) {
    IDLE("IDLE", "待機中"),
    CONNECTING("CONNECTING", "連線中..."),
    LISTENING("LISTENING", "聆聽中，請對著手錶說話"),
    SPEAKING("SPEAKING", "AI 回覆中..."),
    ERROR("ERROR", "發生錯誤")
}

data class SessionUiState(
    val phase: CallPhase = CallPhase.IDLE,
    val bridgeRunning: Boolean = false,
    val activeProvider: AiProviderType = AiProviderType.GEMINI,
    val activeModel: String = "models/gemini-live-1",
    val btDeviceName: String = "尚未偵測",
    val statusDetail: String = "背景橋接尚未啟動",
    val lastUserText: String = "",
    val lastAiText: String = "",
    val logs: List<String> = emptyList()
) {
    val isCallActive: Boolean
        get() = phase == CallPhase.CONNECTING || phase == CallPhase.LISTENING || phase == CallPhase.SPEAKING
}

object SessionStateHolder {
    private val _state = MutableStateFlow(SessionUiState())
    val state: StateFlow<SessionUiState> = _state.asStateFlow()

    fun update(transform: (SessionUiState) -> SessionUiState) {
        _state.update(transform)
    }

    fun appendLog(msg: String) {
        _state.update { current ->
            val updated = (current.logs + msg).takeLast(40)
            current.copy(logs = updated)
        }
    }
}
