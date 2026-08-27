package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import org.junit.Assert.assertEquals
import org.junit.Test

class MapHeaderTest {

    @Test
    fun `chip BRT sem codigo conta todos os veiculos BRT`() {
        val veiculos = listOf(
            veiculo("10", Fonte.BRT),
            veiculo("20", Fonte.BRT),
            veiculo("100", Fonte.SPPO)
        )

        assertEquals(2, contagemDoChip(LinhaSelecionada.Brt(), veiculos))
        assertEquals(1, contagemDoChip(LinhaSelecionada.Brt("10"), veiculos))
    }

    private fun veiculo(codigo: String, fonte: Fonte) = Veiculo(
        prefixo = codigo,
        latitude = -22.9,
        longitude = -43.2,
        velocidadeKmh = null,
        timestampMs = 1L,
        linhaCodigo = codigo,
        fonte = fonte
    )
}
