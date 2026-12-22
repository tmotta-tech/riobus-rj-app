package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import org.junit.Assert.assertEquals
import org.junit.Test

class DeslizePolicyTest {

    @Test
    fun `desliza pelo intervalo entre as duas ultimas posicoes`() {
        assertEquals(20_000L, DeslizePolicy.duracaoMs(Fonte.SPPO, 20_000L, 150.0))
        assertEquals(70_000L, DeslizePolicy.duracaoMs(Fonte.DETRO, 70_000L, 800.0))
    }

    @Test
    fun `primeira mudanca usa um ciclo de consulta da fonte`() {
        assertEquals(15_000L, DeslizePolicy.duracaoMs(Fonte.BRT, null, 100.0))
        assertEquals(90_000L, DeslizePolicy.duracaoMs(Fonte.DETRO, null, 100.0))
    }

    @Test
    fun `teto por fonte segura o atraso do marcador`() {
        assertEquals(30_000L, DeslizePolicy.duracaoMs(Fonte.SPPO, 5 * 60_000L, 500.0))
        assertEquals(120_000L, DeslizePolicy.duracaoMs(Fonte.DETRO, 5 * 60_000L, 500.0))
    }

    @Test
    fun `nunca mais rapido que 120 km por hora nem que o piso`() {
        // 1 km em 2 s seria 1.800 km/h: estica para 30 s (1 km a 120 km/h).
        assertEquals(30_000L, DeslizePolicy.duracaoMs(Fonte.DETRO, 2_000L, 1_000.0))
        assertEquals(DeslizePolicy.MINIMO_MS, DeslizePolicy.duracaoMs(Fonte.SPPO, 200L, 5.0))
    }

    @Test
    fun `salto grande ou nenhum deslocamento vai direto`() {
        assertEquals(0L, DeslizePolicy.duracaoMs(Fonte.SPPO, 20_000L, 3_500.0))
        assertEquals(0L, DeslizePolicy.duracaoMs(Fonte.DETRO, 60_000L, 0.0))
        // Na estrada o DETRO anda 3,8 km entre duas posições: ainda desliza.
        assertEquals(120_000L, DeslizePolicy.duracaoMs(Fonte.DETRO, 129_000L, 3_849.0))
        assertEquals(0L, DeslizePolicy.duracaoMs(Fonte.DETRO, 129_000L, 6_500.0))
    }
}
