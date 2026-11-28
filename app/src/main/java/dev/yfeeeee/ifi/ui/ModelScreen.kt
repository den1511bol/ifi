// IFI — developer: @yfeeeee
package dev.yfeeeee.ifi.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.yfeeeee.ifi.llm.EngineState

@Composable
fun ModelScreen(vm: ModelViewModel) {
    val context = LocalContext.current
    val ui by vm.ui.collectAsState()
    val state by vm.engine.state.collectAsState()
    val report by vm.engine.loadReport.collectAsState()
    val metrics by vm.engine.lastMetrics.collectAsState()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importModel(uri)
    }

    Column(
        Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Языковая модель", style = MaterialTheme.typography.headlineSmall)

        ui.interruptedLoad?.let {
            Card(Modifier.fillMaxWidth()) {
                Text(
                    "Прошлая загрузка модели «$it» оборвалась без ошибки — вероятно, система " +
                        "закрыла приложение из-за нехватки памяти. Попробуйте меньший контекст " +
                        "или меньшую модель.",
                    Modifier.padding(12.dp),
                )
            }
        }
        ui.message?.let {
            Card(Modifier.fillMaxWidth()) { Text(it, Modifier.padding(12.dp)) }
        }

        Text("Состояние: " + when (val s = state) {
            EngineState.Unloaded -> "модель не загружена"
            EngineState.Loading -> "загрузка…"
            EngineState.Ready -> "готова"
            EngineState.Generating -> "генерирует ответ"
            is EngineState.Error -> "ошибка: ${s.message}"
        })

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("1. Получите файл модели", style = MaterialTheme.typography.titleSmall)
                Text(
                    "IFI ничего не скачивает сам. Скачайте на телефон файл " +
                        "qwen2.5-0.5b-instruct-q4_k_m.gguf (около 491 МБ, лицензия Apache-2.0) " +
                        "со страницы Qwen/Qwen2.5-0.5B-Instruct-GGUF на huggingface.co " +
                        "и выберите его ниже. Файл будет скопирован в приватную память IFI.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(
                    onClick = { picker.launch(arrayOf("*/*")) },
                    enabled = ui.importProgress == null && !ui.busy,
                ) { Text("Выбрать файл GGUF…") }
                ui.importProgress?.let { p ->
                    if (p >= 0f) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    OutlinedButton(onClick = vm::cancelImport) { Text("Отменить копирование") }
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("2. Параметры загрузки", style = MaterialTheme.typography.titleSmall)
                Text("Потоки CPU")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(2, 4, 6).forEach { n ->
                        FilterChip(
                            selected = ui.threads == n,
                            onClick = { vm.setThreads(n) },
                            label = { Text("$n") },
                            enabled = !ui.busy,
                        )
                    }
                }
                Text("Размер контекста (токенов)")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1024, 2048, 4096).forEach { n ->
                        FilterChip(
                            selected = ui.contextSize == n,
                            onClick = { vm.setContext(n) },
                            label = { Text("$n") },
                            enabled = !ui.busy,
                        )
                    }
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("3. Модели на устройстве", style = MaterialTheme.typography.titleSmall)
                if (ui.models.isEmpty()) Text("Пока нет ни одной модели")
                ui.models.forEach { f ->
                    Text("${f.name} — ${f.length() / (1024 * 1024)} МБ")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { vm.loadModel(f) },
                            enabled = !ui.busy && ui.importProgress == null &&
                                state != EngineState.Generating,
                        ) { Text("Загрузить") }
                        OutlinedButton(
                            onClick = { vm.deleteModel(f) },
                            enabled = !ui.busy && state != EngineState.Generating,
                        ) { Text("Удалить") }
                    }
                }
                if (state is EngineState.Ready || state is EngineState.Error) {
                    OutlinedButton(onClick = vm::unloadModel, enabled = !ui.busy) {
                        Text("Выгрузить модель (освободить память)")
                    }
                }
            }
        }

        report?.let { r ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Загрузка", style = MaterialTheme.typography.titleSmall)
                    Text("Файл: ${r.modelName} (${r.fileMb} МБ)")
                    Text("Контекст ${r.contextSize}, потоков ${r.threads}")
                    Text("Время загрузки: ${r.loadMs} мс")
                    Text("Системный промпт: ${r.systemPromptMs} мс")
                    Text("RSS до/после: ${r.rssBeforeMb} / ${r.rssAfterMb} МБ")
                }
            }
        }
        metrics?.let { m ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Последний ответ", style = MaterialTheme.typography.titleSmall)
                    Text("Токенов: ${m.tokens}")
                    Text("Обработка запроса: ${m.promptMs} мс")
                    Text("До первого токена: ${m.firstTokenMs} мс")
                    Text("Скорость: %.2f ток/с".format(m.tokensPerSec))
                    Text("RSS сейчас / пик: ${m.rssMb} / ${m.peakRssMb} МБ")
                    if (m.stoppedByUser) Text("Остановлен пользователем")
                }
            }
        }

        Button(onClick = {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("IFI report", vm.buildReport()))
            Toast.makeText(context, "Отчёт скопирован", Toast.LENGTH_SHORT).show()
        }) { Text("Скопировать полный отчёт") }
    }
}
