package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinhaSelecaoPolicyTest {

    private val linha = LinhaSelecionada.Detro(
        codigo = "100D",
        nome = "Centro - Zona Sul",
        rotaId = br.com.riobusrj.data.model.RotaDetroId.normalizar("Centro - Zona Sul"),
        idsInternos = setOf(321L)
    )

    @Test
    fun `rota detro com id interno aceita somente o mesmo id`() {
        assertTrue(linha.corresponde(veiculo(321L)))
        assertFalse(linha.corresponde(veiculo(999L)))
        assertFalse(linha.corresponde(veiculo(null)))
    }

    @Test
    fun `catalogo hidrata ids internos de selecao legada`() {
        val antiga = linha.copy(idsInternos = emptySet())
        val catalogo = listOf(
            br.com.riobusrj.data.model.LinhaDetro(321L, 1536, "100D", "Centro - Zona Sul", "")
        )

        val enriquecida = LinhaSelecaoPolicy.enriquecerIdsDetro(listOf(antiga), catalogo).single()

        assertTrue(enriquecida is LinhaSelecionada.Detro)
        assertEquals(setOf(321L), (enriquecida as LinhaSelecionada.Detro).idsInternos)
    }

    @Test
    fun `rota detro antiga sem id interno preserva fallback pelo codigo`() {
        val antiga = linha.copy(idsInternos = emptySet())

        assertTrue(antiga.corresponde(veiculo(999L)))
    }

    private fun veiculo(rotaId: Long?) = Veiculo(
        prefixo = "D1",
        latitude = -22.9,
        longitude = -43.2,
        velocidadeKmh = 10.0,
        timestampMs = 1L,
        linhaCodigo = "100D",
        fonte = Fonte.DETRO,
        rotaId = rotaId,
        recebidoEmMs = 1L
    )
}
