package com.speakassist.ai

import com.speakassist.ai.audio.DeviceLabel
import com.speakassist.ai.diag.Diagnostics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PrivacyTest {
    @Test fun `los resultados no llevan el nombre del dispositivo Bluetooth`() {
        val route = Diagnostics.routeName(DeviceLabel(1, 8, "Bluetooth A2DP", "Auriculares de Ana"))
        assertEquals("Bluetooth A2DP", Diagnostics.typeOnly(route))
        assertNull(Diagnostics.typeOnly(null))
    }
}
