package com.speakassist.engine

fun interface PieceSink { fun onPiece(bytes: ByteArray): Boolean }

/** Puente JNI. Solo se usa dentro del proceso ":engine"; la aplicación llama a [EngineClient]. */
object NativeLib {
    // Públicas a propósito: Kotlin altera el nombre de las funciones `internal` y JNI no encontraría su implementación.
    @JvmStatic external fun nStart(crashFile: ByteArray)
    @JvmStatic external fun nCaps(): LongArray
    @JvmStatic external fun nLoadBackend(path: ByteArray): Int
    @JvmStatic external fun nSystemInfo(): String

    @JvmStatic external fun nAsrLoad(path: ByteArray): Long
    @JvmStatic external fun nAsrFree(h: Long)
    @JvmStatic external fun nAsrCancel(h: Long, v: Boolean)
    @JvmStatic external fun nAsrTranscribe(h: Long, pcm: FloatArray, lang: ByteArray, threads: Int, audioCtx: Int, prompt: ByteArray, maxTokens: Int): ByteArray?

    @JvmStatic external fun nVadLoad(path: ByteArray): Long
    @JvmStatic external fun nVadFree(h: Long)
    @JvmStatic external fun nVadReset(h: Long)
    @JvmStatic external fun nVadProcess(h: Long, pcm: FloatArray): Float

    @JvmStatic external fun nLlmLoad(path: ByteArray, nCtx: Int, threads: Int, batchThreads: Int): Long
    @JvmStatic external fun nLlmFree(h: Long)
    @JvmStatic external fun nLlmCancel(h: Long, v: Boolean)
    @JvmStatic external fun nLlmThreads(h: Long, threads: Int, batchThreads: Int)
    @JvmStatic external fun nLlmGenerate(h: Long, segs: Array<ByteArray>, trusted: BooleanArray, nPrefix: Int, grammar: ByteArray, maxTokens: Int, temp: Float, seed: Int, cb: PieceSink): DoubleArray?
}
