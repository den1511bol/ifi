// IFI — developer: @yfeeeee
package dev.yfeeeee.ifi

import android.app.Application
import android.content.ComponentCallbacks2
import dev.yfeeeee.ifi.llm.LlamaEngine
import dev.yfeeeee.ifi.llm.ModelStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class IfiApplication : Application() {
    val engine: LlamaEngine by lazy { LlamaEngine(this) }
    val modelStore: ModelStore by lazy { ModelStore(this) }
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Нехватка памяти в системе: останавливаем генерацию, а в фоне выгружаем модель. */
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
            engine.requestStop()
        }
        if (level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE) {
            appScope.launch { engine.unload() }
        }
    }
}
