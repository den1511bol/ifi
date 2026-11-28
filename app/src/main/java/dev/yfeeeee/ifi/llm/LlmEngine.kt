// IFI — developer: @yfeeeee
package dev.yfeeeee.ifi.llm

import dev.yfeeeee.ifi.chat.ChatMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

sealed interface EngineState {
    data object Unloaded : EngineState
    data object Loading : EngineState
    data object Ready : EngineState
    data object Generating : EngineState
    data class Error(val message: String) : EngineState
}

data class ModelConfig(
    val path: String,
    val contextSize: Int = 2048,
    val threads: Int = 4,
    val systemPrompt: String,
)

data class LoadReport(
    val modelName: String,
    val fileMb: Long,
    val contextSize: Int,
    val threads: Int,
    val loadMs: Long,
    val systemPromptMs: Long,
    val rssBeforeMb: Int?,
    val rssAfterMb: Int?,
    val systemInfo: String,
)

data class GenMetrics(
    val tokens: Int,
    val promptMs: Long,
    val firstTokenMs: Long,
    val generationMs: Long,
    val tokensPerSec: Double,
    val rssMb: Int?,
    val peakRssMb: Int?,
    val stoppedByUser: Boolean,
)

/**
 * Контракт локальной языковой модели. UI и диалоговая логика зависят только от него,
 * поэтому движок или модель можно заменить без переделки интерфейса.
 */
interface LlmEngine {
    val state: StateFlow<EngineState>
    val loadReport: StateFlow<LoadReport?>
    val lastMetrics: StateFlow<GenMetrics?>

    /** Загружает модель. Бросает исключение с понятным сообщением при ошибке. */
    suspend fun load(config: ModelConfig)

    /** Освобождает модель и память. Безопасно вызывать в любом состоянии. */
    suspend fun unload()

    /** Сбрасывает диалог (контекст), модель остаётся загруженной. */
    suspend fun newConversation()

    /** Потоково отдаёт ответ на последнее сообщение пользователя из [history]. */
    fun generate(history: List<ChatMessage>): Flow<String>

    /** Просит остановить текущую генерацию. */
    fun requestStop()
}
