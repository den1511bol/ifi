// IFI — developer: @yfeeeee
package dev.yfeeeee.ifi.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File

data class DeviceInfo(val rows: List<Pair<String, String>>) {
    fun toReport(): String =
        "IFI device report\n" + rows.joinToString("\n") { (k, v) -> "$k: $v" }
}

object DeviceDiagnostics {

    fun collect(context: Context): DeviceInfo {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }

        val rows = mutableListOf<Pair<String, String>>()
        rows += "Производитель" to Build.MANUFACTURER
        rows += "Модель (Build.MODEL)" to Build.MODEL
        rows += "Устройство (Build.DEVICE)" to Build.DEVICE
        rows += "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        rows += "Патч безопасности" to (Build.VERSION.SECURITY_PATCH ?: "?")
        rows += "ABI" to Build.SUPPORTED_ABIS.joinToString(", ")
        rows += "64-bit ABI" to Build.SUPPORTED_64_BIT_ABIS.joinToString(", ").ifEmpty { "нет" }
        rows += "Build.HARDWARE" to Build.HARDWARE
        rows += "Build.BOARD" to Build.BOARD
        if (Build.VERSION.SDK_INT >= 31) {
            rows += "SoC (производитель)" to Build.SOC_MANUFACTURER
            rows += "SoC (модель)" to Build.SOC_MODEL
        }
        rows += "Ядер CPU" to Runtime.getRuntime().availableProcessors().toString()
        rows += "CPU (/proc/cpuinfo)" to cpuName()
        rows += "RAM всего" to mb(mem.totalMem)
        rows += "RAM доступно сейчас" to mb(mem.availMem)
        rows += "Мало памяти (lowMemory)" to mem.lowMemory.toString()
        rows += "Лимит heap приложения" to "${am.memoryClass} МБ (large: ${am.largeMemoryClass} МБ)"
        rows += "Малый RAM-режим" to am.isLowRamDevice.toString()
        rows += "Свободно во внутренней памяти" to mb(context.filesDir.usableSpace)
        rows += "Версия IFI" to "0.2.0"
        return DeviceInfo(rows)
    }

    private fun mb(bytes: Long) = "${bytes / (1024 * 1024)} МБ"

    private fun cpuName(): String = try {
        File("/proc/cpuinfo").readLines()
            .firstOrNull { it.startsWith("Hardware", ignoreCase = true) }
            ?.substringAfter(":")?.trim()
            ?: "недоступно"
    } catch (e: Exception) {
        "недоступно"
    }
}
