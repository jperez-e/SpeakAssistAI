package com.speakassist.ai.audio

import org.junit.Assert.assertEquals
import org.junit.Test

/** En 0.1.0 un efecto de audio que se activaba bien provocaba una recursión infinita («stack size 1035KB»). */
class KeepWorkingTest {
    @Test fun conservaLosQueFuncionanYLiberaElResto() {
        val released = mutableListOf<String>()
        val kept = keepWorking<String>(
            listOf({ "eco" }, { null }, { "ruido" }, { error("no se pudo crear") }, { "ganancia" }),
            enable = { if (it == "ganancia") error("no se pudo activar") else it == "eco" }, release = { released += it },
        )
        assertEquals(listOf("eco"), kept)
        assertEquals(listOf("ruido", "ganancia"), released)
    }
}
