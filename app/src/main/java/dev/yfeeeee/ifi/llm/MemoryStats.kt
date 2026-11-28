// IFI — developer: @yfeeeee
package dev.yfeeeee.ifi.llm

import java.io.File

/** Потребление памяти процессом (из /proc/self/status). */
object MemoryStats {
    fun rssMb(): Int? = readKb("VmRSS")?.let { it / 1024 }
    fun peakRssMb(): Int? = readKb("VmHWM")?.let { it / 1024 }

    private fun readKb(key: String): Int? = try {
        File("/proc/self/status").readLines()
            .firstOrNull { it.startsWith("$key:") }
            ?.substringAfter(":")?.trim()?.split(" ")?.firstOrNull()?.toIntOrNull()
    } catch (e: Exception) {
        null
    }
}
