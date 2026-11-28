// IFI — developer: @yfeeeee
package dev.yfeeeee.ifi.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.yfeeeee.ifi.llm.LlmEngine
import dev.yfeeeee.ifi.llm.StubLlmEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch

enum class Role { USER, ASSISTANT }

data class ChatMessage(val role: Role, val text: String)

class ChatViewModel(
    val engine: LlmEngine = StubLlmEngine(),
) : ViewModel() {

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _generating = MutableStateFlow(false)
    val generating: StateFlow<Boolean> = _generating.asStateFlow()

    private var job: Job? = null

    fun send(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || _generating.value) return

        _messages.value = _messages.value + ChatMessage(Role.USER, trimmed) +
            ChatMessage(Role.ASSISTANT, "")
        val history = _messages.value.dropLast(1)
        _generating.value = true

        job = viewModelScope.launch {
            engine.generate(history)
                .catch { e -> appendToLast("\n[Ошибка: ${e.message}]") }
                .onCompletion { _generating.value = false }
                .collect { chunk -> appendToLast(chunk) }
        }
    }

    fun stop() {
        job?.cancel()
    }

    private fun appendToLast(chunk: String) {
        val list = _messages.value
        if (list.isEmpty()) return
        val last = list.last()
        _messages.value = list.dropLast(1) + last.copy(text = last.text + chunk)
    }
}
