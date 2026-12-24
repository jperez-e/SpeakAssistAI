package com.speakassist.engine

import java.io.File

/** Variantes de cálculo incluidas en el APK, de la más rápida a la más conservadora. */
enum class CpuVariant(val file: String, private val hwcap: Long, private val hwcap2: Long) {
    I8MM("libggml-cpu-android_armv8.6_1.so", ATOMICS or FP16 or DOTPROD, I8MM_BIT or BF16),
    FP16_DOTPROD("libggml-cpu-android_armv8.2_2.so", ATOMICS or FP16 or DOTPROD, 0),
    DOTPROD_ONLY("libggml-cpu-android_armv8.2_1.so", ATOMICS or DOTPROD, 0),
    BASE("libggml-cpu-android_armv8.0_1.so", 0, 0);

    fun supported(cap: Long, cap2: Long) = cap and hwcap == hwcap && cap2 and hwcap2 == hwcap2

    companion object {
        /** La más rápida que la CPU declara y que no haya provocado antes un cierre. [BASE] es siempre el último recurso. */
        fun choose(cap: Long, cap2: Long, blocked: Set<String>): CpuVariant =
            entries.firstOrNull { it.supported(cap, cap2) && it.file !in blocked } ?: BASE
    }
}

private const val ATOMICS = 1L shl 8
private const val FP16 = (1L shl 9) or (1L shl 10)
private const val DOTPROD = 1L shl 20
private const val I8MM_BIT = 1L shl 13
private const val BF16 = 1L shl 14

/** Variantes que cerraron el proceso de IA con esta versión de la app. Una versión nueva empieza de cero. */
class BlockedVariants(dir: File, private val version: String) {
    private val file = File(dir, "variantes-bloqueadas.txt")
    fun read(): Set<String> = runCatching { file.readLines().let { if (it.firstOrNull() == version) it.drop(1).filter(String::isNotBlank).toSet() else emptySet() } }.getOrDefault(emptySet())
    fun add(name: String) { if (name != CpuVariant.BASE.file) file.writeText((listOf(version) + (read() + name)).joinToString("\n")) }
    fun clear() { file.delete() }
}
