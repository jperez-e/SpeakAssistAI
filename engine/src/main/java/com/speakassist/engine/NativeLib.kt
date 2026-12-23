package com.speakassist.engine

import android.content.Context

fun interface PieceSink { fun onPiece(bytes: ByteArray): Boolean }

object NativeLib {
    @Volatile private var devices = -1

    /** Carga las bibliotecas y elige la variante de CPU adecuada. Lanza una excepción si no hay backend utilizable. */
    @Synchronized
    fun ensure(context: Context) {
        if (devices > 0) return
        System.loadLibrary("speakassist")
        devices = nInit(context.applicationInfo.nativeLibraryDir)
        check(devices > 0) { "No se encontró un backend de CPU compatible" }
    }

    fun systemInfo(context: Context): String { ensure(context); return nSystemInfo() }

    // Públicas a propósito: Kotlin altera el nombre de las funciones `internal` y JNI no encontraría su implementación.
    @JvmStatic private external fun nInit(libDir: String): Int
    @JvmStatic private external fun nSystemInfo(): String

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
