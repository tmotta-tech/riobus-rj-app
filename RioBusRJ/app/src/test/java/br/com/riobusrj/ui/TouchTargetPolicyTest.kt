package br.com.riobusrj.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class TouchTargetPolicyTest {
    @Test
    fun alvo_minimo_de_toque_segue_material() {
        assertEquals(48, TOUCH_TARGET_MIN_DP)
    }
}
