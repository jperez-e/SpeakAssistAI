package com.speakassist.engine

import android.content.Context

internal fun interface PieceSink { fun onPiece(bytes: ByteArray): Boolean }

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

    @JvmStatic private external fun nInit(libDir: String): Int
    @JvmStatic private external fun nSystemInfo(): String

    @JvmStatic internal external fun nAsrLoad(path: ByteArray): Long
    @JvmStatic internal external fun nAsrFree(h: Long)
    @JvmStatic internal external fun nAsrCancel(h: Long, v: Boolean)
    @JvmStatic internal external fun nAsrTranscribe(h: Long, pcm: FloatArray, lang: ByteArray, threads: Int, audioCtx: Int, prompt: ByteArray, maxTokens: Int): ByteArray?

    @JvmStatic internal external fun nVadLoad(path: ByteArray): Long
    @JvmStatic internal external fun nVadFree(h: Long)
    @JvmStatic internal external fun nVadReset(h: Long)
    @JvmStatic internal external fun nVadProcess(h: Long, pcm: FloatArray): Float

    @JvmStatic internal external fun nLlmLoad(path: ByteArray, nCtx: Int, threads: Int, batchThreads: Int): Long
    @JvmStatic internal external fun nLlmFree(h: Long)
    @JvmStatic internal external fun nLlmCancel(h: Long, v: Boolean)
    @JvmStatic internal external fun nLlmThreads(h: Long, threads: Int, batchThreads: Int)
    @JvmStatic internal external fun nLlmGenerate(h: Long, segs: Array<ByteArray>, trusted: BooleanArray, nPrefix: Int, grammar: ByteArray, maxTokens: Int, temp: Float, seed: Int, cb: PieceSink): DoubleArray?
}
