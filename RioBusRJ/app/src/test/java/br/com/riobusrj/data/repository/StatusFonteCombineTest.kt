package br.com.riobusrj.data.repository

import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.StatusFonte
import org.junit.Assert.assertEquals
import org.junit.Test

class StatusFonteCombineTest {
    @Test
    fun `combina lotes preservando o GPS mais recente`() {
        val combinado = combinarStatusFonte(
            StatusFonte(EstadoFonte.FRESH, observadoEmMs = 3_000, veiculos = 2, dadosEmMs = 2_500),
            StatusFonte(EstadoFonte.FRESH, observadoEmMs = 4_000, veiculos = 3, dadosEmMs = 3_500)
        )

        assertEquals(3_000L, combinado.observadoEmMs)
        assertEquals(3_500L, combinado.dadosEmMs)
        assertEquals(5, combinado.veiculos)
    }
}
