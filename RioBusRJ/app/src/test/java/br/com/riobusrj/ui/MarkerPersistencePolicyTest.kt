package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkerPersistencePolicyTest {

    private val agora = 1_000_000L

    private fun veiculo(
        prefixo: String,
        latitude: Double,
        longitude: Double,
        recebidoEmMs: Long = agora,
        paradoDesdeMs: Long? = null
    ) = Veiculo(
        prefixo = prefixo,
        latitude = latitude,
        longitude = longitude,
        velocidadeKmh = 0.0,
        timestampMs = agora,
        linhaCodigo = "100",
        fonte = Fonte.SPPO,
        recebidoEmMs = recebidoEmMs,
        paradoDesdeMs = paradoDesdeMs
    )

    @Test
    fun `retorna marcadores distantes sem depender da camera`() {
        val veiculos = listOf(
            veiculo("A", -22.9, -43.2),
            veiculo("B", -10.0, -35.0)
        )

        val resultado = selecionarMarcadores(veiculos, ocultarInativos = false, agoraMs = agora)

        assertEquals(setOf("A", "B"), resultado.map { it.prefixo }.toSet())
    }

    @Test
    fun `mantem parado recebido recentemente quando oculta inativos`() {
        val parado = veiculo(
            prefixo = "PARADO",
            latitude = -22.9,
            longitude = -43.2,
            recebidoEmMs = agora - 30_000,
            paradoDesdeMs = agora - 20 * 60_000
        )

        val resultado = selecionarMarcadores(listOf(parado), ocultarInativos = true, agoraMs = agora)

        assertEquals(listOf("PARADO"), resultado.map { it.prefixo })
    }

    @Test
    fun `snapshot antigo fica visualmente atenuado mesmo com timestamp GPS futuro`() {
        val stale = veiculo(
            prefixo = "STALE",
            latitude = -22.9,
            longitude = -43.2,
            recebidoEmMs = agora - 6 * 60_000
        ).copy(timestampMs = agora + 60_000)

        assertEquals(0.35f, alphaMarcador(stale, agora))
    }

    @Test
    fun `linha sem selecao nao rouba indice zero`() {
        val v = veiculo("ORFAO", -22.9, -43.2).copy(linhaCodigo = "999")

        assertEquals(-1, indiceDaLinha(listOf(LinhaSelecionada.Sppo("100")), v))
    }

    @Test
    fun `atraso usa momento de recebimento e nao timestamp GPS`() {
        val v = veiculo("BRT", -22.9, -43.2, recebidoEmMs = agora - 45_000)
            .copy(timestampMs = agora - 2 * 60 * 60_000)

        assertTrue(isSinalAtrasado(v, agora))
        assertFalse(isSinalAtrasado(v.copy(recebidoEmMs = agora - 1_000), agora))
    }

    @Test
    fun `tempo da posicao mostra idade do ping em vez da velocidade`() {
        assertEquals("45s", tempoDesdePing(agora - 45_000, agora))
        assertEquals("2 min", tempoDesdePing(agora - 2 * 60_000, agora))
        assertEquals("—", tempoDesdePing(agora - 3_600_000, agora))
    }
}
