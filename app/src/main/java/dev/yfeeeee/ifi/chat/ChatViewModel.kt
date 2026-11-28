// IFI — developer: @yfeeeee
package dev.yfeeeee.ifi.chat

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.yfeeeee.ifi.IfiApplication
import dev.yfeeeee.ifi.llm.EngineState
import dev.yfeeeee.ifi.llm.GenMetrics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class Role { USER, ASSISTANT }

data class ChatMessage(val role: Role, val text: String)

class ChatViewModel(app: Application) : AndroidViewModel(app) {

    private val engine = (app as IfiApplication).engine

    val engineState: StateFlow<EngineState> = engine.state
    val metrics: StateFlow<GenMetrics?> = engine.lastMetrics

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _generating = MutableStateFlow(false)
    val generating: StateFlow<Boolean> = _generating.asStateFlow()

    private var job: Job? = null

    fun send(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || _generating.value) return

        _messages.value = _messages.value + ChatMessage(Role.USER, trimmed)
        if (engine.state.value !is EngineState.Ready) {
            _messages.value = _messages.value + ChatMessage(
                Role.ASSISTANT,
                "Модель не загружена. Откройте вкладку «Модель» и загрузите её.",
            )
            return
        }
        _messages.value = _messages.value + ChatMessage(Role.ASSISTANT, "")
        val history = _messages.value.dropLast(1)
        _generating.value = true

        job = viewModelScope.launch {
            try {
                engine.generate(history).collect { chunk -> appendToLast(chunk) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                appendToLast("\n[Ошибка: ${e.message}]")
            } finally {
                _generating.value = false
            }
        }
    }

    fun stop() {
        engine.requestStop()
        job?.cancel()
    }

    fun newChat() {
        val running = job
        engine.requestStop()
        viewModelScope.launch {
            running?.cancelAndJoin()
            _messages.value = emptyList()
            if (engine.state.value is EngineState.Ready) {
                runCatching { engine.newConversation() }
            }
        }
    }

    private fun appendToLast(chunk: String) {
        val list = _messages.value
        if (list.isEmpty()) return
        val last = list.last()
        _messages.value = list.dropLast(1) + last.copy(text = last.text + chunk)
    }
}
