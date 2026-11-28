// IFI — developer: @yfeeeee
package dev.yfeeeee.ifi.llm

import android.content.Context
import android.util.Log
import dev.yfeeeee.ifi.chat.ChatMessage
import dev.yfeeeee.ifi.chat.Role
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File

/** Реализация [LlmEngine] поверх llama.cpp. Все нативные вызовы идут в одном потоке. */
class LlamaEngine(private val context: Context) : LlmEngine {

    private companion object {
        const val TAG = "LlamaEngine"
        const val MAX_NEW_TOKENS = 512
    }

    private val bridge = NativeBridge()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)

    private val _state = MutableStateFlow<EngineState>(EngineState.Unloaded)
    override val state: StateFlow<EngineState> = _state.asStateFlow()

    private val _loadReport = MutableStateFlow<LoadReport?>(null)
    override val loadReport: StateFlow<LoadReport?> = _loadReport.asStateFlow()

    private val _lastMetrics = MutableStateFlow<GenMetrics?>(null)
    override val lastMetrics: StateFlow<GenMetrics?> = _lastMetrics.asStateFlow()

    @Volatile private var cancelFlag = false
    private var nativeReady = false
    private var systemPrompt = ""

    private fun ensureNative() {
        if (nativeReady) return
        System.loadLibrary("ifi-llm")
        bridge.nativeInit(context.applicationInfo.nativeLibraryDir.toByteArray(Charsets.UTF_8))
        nativeReady = true
    }

    override suspend fun load(config: ModelConfig) = withContext(dispatcher) {
        check(_state.value !is EngineState.Loading && _state.value !is EngineState.Generating) {
            "Модель занята"
        }
        if (_state.value is EngineState.Ready) {
            bridge.nativeUnload()
        }
        cancelFlag = false
        _state.value = EngineState.Loading
        _loadReport.value = null
        _lastMetrics.value = null

        val file = File(config.path)
        val rssBefore = MemoryStats.rssMb()
        try {
            require(file.isFile && file.canRead()) { "Файл модели недоступен" }
            ensureNative()

            val t0 = System.nanoTime()
            when (bridge.nativeLoad(config.path.toByteArray(Charsets.UTF_8))) {
                0 -> {}
                2 -> throw OutOfMemoryError("Не хватило памяти при загрузке модели")
                else -> throw IllegalStateException(
                    "llama.cpp не смог загрузить файл (неподдерживаемый или повреждённый GGUF)"
                )
            }
            when (bridge.nativePrepare(config.contextSize, config.threads)) {
                0 -> {}
                2 -> throw OutOfMemoryError("Не хватило памяти для контекста ${config.contextSize}")
                else -> throw IllegalStateException("Не удалось создать контекст модели")
            }
            val loadMs = (System.nanoTime() - t0) / 1_000_000

            val t1 = System.nanoTime()
            if (bridge.nativeProcessSystemPrompt(config.systemPrompt.toByteArray(Charsets.UTF_8)) != 0) {
                throw IllegalStateException("Не удалось обработать системный промпт")
            }
            val spMs = (System.nanoTime() - t1) / 1_000_000

            systemPrompt = config.systemPrompt
            _loadReport.value = LoadReport(
                modelName = file.name,
                fileMb = file.length() / (1024 * 1024),
                contextSize = config.contextSize,
                threads = config.threads,
                loadMs = loadMs,
                systemPromptMs = spMs,
                rssBeforeMb = rssBefore,
                rssAfterMb = MemoryStats.rssMb(),
                systemInfo = String(bridge.nativeSystemInfo(), Charsets.UTF_8).trim(),
            )
            _state.value = EngineState.Ready
        } catch (e: Throwable) {
            Log.e(TAG, "load failed", e)
            runCatching { bridge.nativeUnload() }
            _state.value = EngineState.Error(e.message ?: e.javaClass.simpleName)
            _loadReport.value = null
            if (e is CancellationException) throw e
            throw if (e is OutOfMemoryError) IllegalStateException(e.message, e) else e
        }
    }

    override suspend fun unload() {
        cancelFlag = true
        withContext(dispatcher) {
            if (nativeReady) runCatching { bridge.nativeUnload() }
            _state.value = EngineState.Unloaded
            _loadReport.value = null
            cancelFlag = false
        }
    }

    override suspend fun newConversation() = withContext(dispatcher) {
        check(_state.value is EngineState.Ready) { "Модель не готова" }
        if (bridge.nativeProcessSystemPrompt(systemPrompt.toByteArray(Charsets.UTF_8)) != 0) {
            _state.value = EngineState.Error("Не удалось сбросить диалог")
            error("Не удалось сбросить диалог")
        }
    }

    override fun requestStop() {
        cancelFlag = true
    }

    override fun generate(history: List<ChatMessage>): Flow<String> = flow {
        val prompt = history.lastOrNull { it.role == Role.USER }?.text
            ?: error("Нет сообщения пользователя")
        check(_state.value is EngineState.Ready) { "Модель не готова" }

        cancelFlag = false
        _state.value = EngineState.Generating
        val t0 = System.nanoTime()
        var promptMs = 0L
        var firstTokenMs = -1L
        var genStart = 0L
        var tokens = 0
        var stopped = false
        var failure: Throwable? = null

        try {
            val rc = bridge.nativeProcessUserPrompt(prompt.toByteArray(Charsets.UTF_8), MAX_NEW_TOKENS)
            if (rc == 3) throw IllegalStateException("Сообщение слишком длинное для контекста")
            if (rc != 0) throw IllegalStateException("Ошибка обработки запроса (код $rc)")
            promptMs = (System.nanoTime() - t0) / 1_000_000
            genStart = System.nanoTime()

            while (true) {
                if (cancelFlag) { stopped = true; break }
                currentCoroutineContext().ensureActive()
                val bytes = bridge.nativeGenerateNextToken() ?: break
                tokens++
                if (firstTokenMs < 0) firstTokenMs = (System.nanoTime() - t0) / 1_000_000
                if (bytes.isNotEmpty()) emit(String(bytes, Charsets.UTF_8))
            }
            if (!stopped && bridge.nativeLastError() != 0) {
                throw IllegalStateException("Ошибка генерации в llama.cpp")
            }
        } catch (e: CancellationException) {
            stopped = true
            throw e
        } catch (e: Throwable) {
            failure = e
            throw e
        } finally {
            runCatching { bridge.nativeCommitAssistant() }
            val genMs = if (genStart > 0) (System.nanoTime() - genStart) / 1_000_000 else 0L
            _lastMetrics.value = GenMetrics(
                tokens = tokens,
                promptMs = promptMs,
                firstTokenMs = firstTokenMs.coerceAtLeast(0),
                generationMs = genMs,
                tokensPerSec = if (genMs > 0) tokens * 1000.0 / genMs else 0.0,
                rssMb = MemoryStats.rssMb(),
                peakRssMb = MemoryStats.peakRssMb(),
                stoppedByUser = stopped,
            )
            _state.value = failure?.let { EngineState.Error(it.message ?: "Ошибка генерации") }
                ?: EngineState.Ready
        }
    }.flowOn(dispatcher)
}
