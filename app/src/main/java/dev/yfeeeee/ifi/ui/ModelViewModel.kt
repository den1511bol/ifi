// IFI — developer: @yfeeeee
package dev.yfeeeee.ifi.ui

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.yfeeeee.ifi.IfiApplication
import dev.yfeeeee.ifi.core.Persona
import dev.yfeeeee.ifi.diagnostics.DeviceDiagnostics
import dev.yfeeeee.ifi.llm.EngineState
import dev.yfeeeee.ifi.llm.ModelConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class ModelUiState(
    val models: List<File> = emptyList(),
    val importProgress: Float? = null,   // 0..1, либо -1 если размер неизвестен
    val busy: Boolean = false,
    val message: String? = null,
    val threads: Int = 4,
    val contextSize: Int = 2048,
    val interruptedLoad: String? = null,
)

class ModelViewModel(private val app: Application) : AndroidViewModel(app) {

    private val ifi = app as IfiApplication
    val engine = ifi.engine
    private val store = ifi.modelStore
    private val persona = Persona()

    private val _ui = MutableStateFlow(ModelUiState())
    val ui: StateFlow<ModelUiState> = _ui.asStateFlow()

    private var importJob: Job? = null

    init {
        _ui.update { it.copy(models = store.list(), interruptedLoad = store.consumeInterruptedLoad()) }
    }

    fun setThreads(n: Int) = _ui.update { it.copy(threads = n) }
    fun setContext(n: Int) = _ui.update { it.copy(contextSize = n) }
    fun dismissMessage() = _ui.update { it.copy(message = null, interruptedLoad = null) }

    fun importModel(uri: Uri) {
        if (importJob?.isActive == true) return
        importJob = viewModelScope.launch {
            _ui.update { it.copy(importProgress = -1f, message = null) }
            try {
                val file = store.import(uri) { copied, total ->
                    val p = if (total > 0) copied.toFloat() / total else -1f
                    _ui.update { it.copy(importProgress = p) }
                }
                _ui.update {
                    it.copy(models = store.list(), importProgress = null,
                        message = "Модель скопирована: ${file.name} (${file.length() / (1024 * 1024)} МБ)")
                }
            } catch (e: CancellationException) {
                _ui.update { it.copy(importProgress = null, message = "Копирование отменено") }
                throw e
            } catch (e: Throwable) {
                _ui.update { it.copy(importProgress = null, message = "Ошибка импорта: ${e.message}") }
            }
        }
    }

    fun cancelImport() {
        importJob?.cancel()
    }

    fun loadModel(file: File) {
        if (_ui.value.busy) return
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        // Защита от заведомо непосильной модели: файл больше 60% всей RAM.
        if (file.length() > mem.totalMem * 0.6) {
            _ui.update {
                it.copy(message = "Модель слишком велика для этого устройства: " +
                    "${file.length() / (1024 * 1024)} МБ при RAM ${mem.totalMem / (1024 * 1024)} МБ. " +
                    "Загрузка отменена, чтобы не вызвать вылет.")
            }
            return
        }
        viewModelScope.launch {
            _ui.update { it.copy(busy = true, message = null) }
            store.markLoadStarted(file.name)
            try {
                val s = _ui.value
                engine.load(ModelConfig(file.absolutePath, s.contextSize, s.threads, persona.systemPrompt))
                _ui.update { it.copy(message = "Модель загружена") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _ui.update { it.copy(message = "Ошибка загрузки: ${e.message}") }
            } finally {
                store.markLoadFinished()
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    fun unloadModel() {
        viewModelScope.launch {
            _ui.update { it.copy(busy = true) }
            engine.unload()
            _ui.update { it.copy(busy = false, message = "Модель выгружена, память освобождена") }
        }
    }

    fun deleteModel(file: File) {
        viewModelScope.launch {
            if (engine.loadReport.value?.modelName == file.name) engine.unload()
            store.delete(file)
            _ui.update { it.copy(models = store.list(), message = "Удалено: ${file.name}") }
        }
    }

    /** Полный отчёт для передачи разработчикам. */
    fun buildReport(): String {
        val sb = StringBuilder(DeviceDiagnostics.collect(app).toReport())
        sb.append("\n\n--- Модель ---\n")
        sb.append("Состояние: ").append(
            when (val s = engine.state.value) {
                is EngineState.Error -> "ошибка: ${s.message}"
                else -> s.toString()
            }
        ).append('\n')
        engine.loadReport.value?.let {
            sb.append("Файл: ${it.modelName} (${it.fileMb} МБ)\n")
            sb.append("Контекст: ${it.contextSize}, потоков: ${it.threads}\n")
            sb.append("Загрузка модели: ${it.loadMs} мс\n")
            sb.append("Системный промпт: ${it.systemPromptMs} мс\n")
            sb.append("RSS до/после загрузки: ${it.rssBeforeMb} / ${it.rssAfterMb} МБ\n")
            sb.append("llama.cpp: ${it.systemInfo}\n")
        }
        engine.lastMetrics.value?.let {
            sb.append("\n--- Последняя генерация ---\n")
            sb.append("Токенов: ${it.tokens}\n")
            sb.append("Обработка запроса: ${it.promptMs} мс\n")
            sb.append("До первого токена: ${it.firstTokenMs} мс\n")
            sb.append("Генерация: ${it.generationMs} мс, %.2f ток/с\n".format(it.tokensPerSec))
            sb.append("RSS сейчас/пик: ${it.rssMb} / ${it.peakRssMb} МБ\n")
            sb.append("Остановлена пользователем: ${it.stoppedByUser}\n")
        }
        return sb.toString()
    }
}
