package br.com.riobusrj.ui

import br.com.riobusrj.R
import org.junit.Assert.assertEquals
import org.junit.Test

class EtaLabelTest {
    @Test
    fun `eta usa rotulo de estimativa teorica`() {
        assertEquals(R.string.metrica_estimativa_teorica, rotuloEta())
    }
}
