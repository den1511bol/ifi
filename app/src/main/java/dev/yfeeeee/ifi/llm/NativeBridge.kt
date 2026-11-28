// IFI — developer: @yfeeeee
package dev.yfeeeee.ifi.llm

/**
 * Тонкая JNI-обёртка. Весь текст передаётся байтами UTF-8 (корректно для эмодзи и кириллицы).
 * Вызывать только из одного потока (это делает [LlamaEngine]).
 */
internal class NativeBridge {
    external fun nativeInit(nativeLibDir: ByteArray)
    external fun nativeLoad(modelPath: ByteArray): Int
    external fun nativePrepare(nCtx: Int, nThreads: Int): Int
    external fun nativeSystemInfo(): ByteArray
    external fun nativeProcessSystemPrompt(prompt: ByteArray): Int
    external fun nativeProcessUserPrompt(prompt: ByteArray, nPredict: Int): Int
    external fun nativeGenerateNextToken(): ByteArray?
    external fun nativeLastError(): Int
    external fun nativeCommitAssistant()
    external fun nativeUnload()
}
