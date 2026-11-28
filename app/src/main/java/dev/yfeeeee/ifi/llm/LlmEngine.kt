// IFI — developer: @yfeeeee
package dev.yfeeeee.ifi.llm

import dev.yfeeeee.ifi.chat.ChatMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Контракт локальной языковой модели. Реализации (llama.cpp и др.)
 * подключаются позже без изменений в UI и диалоговой логике.
 */
interface LlmEngine {
    val name: String
    val isReady: Boolean

    /** Потоково отдаёт фрагменты ответа. */
    fun generate(history: List<ChatMessage>): Flow<String>
}

/** Заглушка IFI 0.1: модель ещё не подключена. */
class StubLlmEngine : LlmEngine {
    override val name = "Заглушка (модель не подключена)"
    override val isReady = false

    override fun generate(history: List<ChatMessage>): Flow<String> = flow {
        val text = "Локальная модель ещё не подключена (IFI 0.1). " +
            "Это ответ-заглушка для проверки интерфейса."
        for (word in text.split(" ")) {
            emit("$word ")
            delay(30)
        }
    }
}
