// IFI — developer: @yfeeeee
package dev.yfeeeee.ifi.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.yfeeeee.ifi.chat.ChatViewModel
import dev.yfeeeee.ifi.chat.Role
import dev.yfeeeee.ifi.diagnostics.DeviceDiagnostics
import dev.yfeeeee.ifi.llm.EngineState

private val tabs = listOf("Главная", "Чат", "Модель", "Диагностика")

@Composable
fun IfiApp() {
    MaterialTheme {
        var tab by remember { mutableIntStateOf(0) }
        val chatVm: ChatViewModel = viewModel()
        val modelVm: ModelViewModel = viewModel()

        Scaffold(
            bottomBar = {
                NavigationBar {
                    tabs.forEachIndexed { i, title ->
                        NavigationBarItem(
                            selected = tab == i,
                            onClick = { tab = i },
                            icon = {},
                            label = { Text(title) },
                            alwaysShowLabel = true,
                        )
                    }
                }
            },
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                when (tab) {
                    0 -> HomeScreen(chatVm, onOpenChat = { tab = 1 }, onOpenModel = { tab = 2 })
                    1 -> ChatScreen(chatVm)
                    2 -> ModelScreen(modelVm)
                    else -> DiagnosticsScreen()
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(vm: ChatViewModel, onOpenChat: () -> Unit, onOpenModel: () -> Unit) {
    val engineState by vm.engineState.collectAsState()
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("IFI", style = MaterialTheme.typography.displayLarge)
        Text("Персональный автономный ассистент", style = MaterialTheme.typography.titleMedium)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Версия 0.2.0 (прототип)")
                Text("Языковая модель: " + when (engineState) {
                    EngineState.Ready, EngineState.Generating -> "готова"
                    EngineState.Loading -> "загружается"
                    is EngineState.Error -> "ошибка"
                    EngineState.Unloaded -> "не загружена"
                })
                Text("Разработчик: @yfeeeee")
            }
        }
        Button(onClick = onOpenChat, modifier = Modifier.fillMaxWidth()) { Text("Открыть чат") }
        Button(onClick = onOpenModel, modifier = Modifier.fillMaxWidth()) {
            Text("Модель и диагностика")
        }
    }
}

@Composable
private fun ChatScreen(vm: ChatViewModel) {
    val messages by vm.messages.collectAsState()
    val generating by vm.generating.collectAsState()
    val engineState by vm.engineState.collectAsState()
    val metrics by vm.metrics.collectAsState()
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, messages.lastOrNull()?.text?.length) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                when (engineState) {
                    EngineState.Ready -> "Модель готова"
                    EngineState.Generating -> "Генерация…"
                    EngineState.Loading -> "Модель загружается…"
                    is EngineState.Error -> "Ошибка модели (см. вкладку «Модель»)"
                    EngineState.Unloaded -> "Модель не загружена (вкладка «Модель»)"
                },
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(onClick = { vm.newChat() }) { Text("Новый чат") }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(messages) { m ->
                val mine = m.role == Role.USER
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
                ) {
                    Card(Modifier.fillMaxWidth(0.85f)) {
                        Text(
                            (if (mine) "Вы: " else "IFI: ") + m.text,
                            Modifier.padding(12.dp),
                        )
                    }
                }
            }
        }
        metrics?.let { m ->
            Text(
                "%d ток., %.1f ток/с, до первого токена %d мс".format(
                    m.tokens, m.tokensPerSec, m.firstTokenMs),
                style = MaterialTheme.typography.labelSmall,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Сообщение") },
            )
            if (generating) {
                Button(onClick = { vm.stop() }) { Text("Стоп") }
            } else {
                Button(onClick = { vm.send(input); input = "" }) { Text("Отпр.") }
            }
        }
    }
}

@Composable
private fun DiagnosticsScreen() {
    val context = LocalContext.current
    var info by remember { mutableStateOf(DeviceDiagnostics.collect(context)) }

    Column(
        Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Диагностика устройства", style = MaterialTheme.typography.headlineSmall)
        info.rows.forEach { (k, v) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(k, Modifier.weight(0.5f), style = MaterialTheme.typography.bodyMedium)
                Text(v, Modifier.weight(0.5f), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Button(onClick = { info = DeviceDiagnostics.collect(context) }) { Text("Обновить") }
        Button(onClick = {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("IFI report", info.toReport()))
            Toast.makeText(context, "Отчёт скопирован", Toast.LENGTH_SHORT).show()
        }) { Text("Скопировать отчёт") }
    }
}
