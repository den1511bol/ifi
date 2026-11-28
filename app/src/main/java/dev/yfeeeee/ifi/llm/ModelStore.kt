// IFI — developer: @yfeeeee
package dev.yfeeeee.ifi.llm

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Хранит GGUF-модели в приватном каталоге приложения. Модели не входят в APK
 * и не скачиваются автоматически: пользователь сам выбирает файл на телефоне.
 */
class ModelStore(private val context: Context) {

    private val dir = File(context.filesDir, "models").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("ifi_models", Context.MODE_PRIVATE)

    fun list(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".gguf", ignoreCase = true) }
            ?.sortedBy { it.name } ?: emptyList()

    fun delete(file: File): Boolean = file.parentFile == dir && file.delete()

    fun freeSpaceBytes(): Long = dir.usableSpace

    /** Маркер «загрузка началась, но не завершилась» — для обнаружения аварийного завершения. */
    fun markLoadStarted(name: String) {
        prefs.edit().putString("loading", name).commit()
    }

    fun markLoadFinished() {
        prefs.edit().remove("loading").commit()
    }

    /** Имя модели, загрузка которой прервалась аварийно (и сбрасывает маркер), либо null. */
    fun consumeInterruptedLoad(): String? {
        val name = prefs.getString("loading", null)
        if (name != null) prefs.edit().remove("loading").commit()
        return name
    }

    /** Копирует выбранный пользователем файл в приватное хранилище. */
    suspend fun import(uri: Uri, onProgress: (copied: Long, total: Long) -> Unit): File =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            var name = "model.gguf"
            var total = -1L
            resolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (ni >= 0) name = c.getString(ni) ?: name
                    if (si >= 0 && !c.isNull(si)) total = c.getLong(si)
                }
            }
            name = name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_")
            if (!name.endsWith(".gguf", ignoreCase = true)) name += ".gguf"

            if (total > 0 && total + 200L * 1024 * 1024 > dir.usableSpace) {
                throw IOException("Недостаточно свободного места для копирования модели")
            }

            val part = File(dir, "$name.part")
            val target = File(dir, name)
            try {
                resolver.openInputStream(uri)?.use { input ->
                    val header = ByteArray(4)
                    var read = 0
                    while (read < 4) {
                        val n = input.read(header, read, 4 - read)
                        if (n < 0) break
                        read += n
                    }
                    if (read < 4 || String(header, Charsets.US_ASCII) != "GGUF") {
                        throw IOException("Это не GGUF-файл (нет заголовка GGUF)")
                    }
                    part.outputStream().use { out ->
                        out.write(header)
                        var copied = 4L
                        val buf = ByteArray(1 shl 20)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            copied += n
                            onProgress(copied, total)
                        }
                    }
                } ?: throw IOException("Не удалось открыть выбранный файл")
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) throw IOException("Не удалось сохранить модель")
                target
            } catch (e: Throwable) {
                part.delete()
                throw e
            }
        }
}
