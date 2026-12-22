package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkerPersistencePolicyTest {

    private val agora = 1_791_900_000_000L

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
            recebidoEmMs = agora - 46 * 60_000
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
    fun `ping com GPS velho que acabou de chegar nao aparece como ao vivo`() {
        val atrasado = veiculo("ATRASADO", -22.9, -43.2, recebidoEmMs = agora)
            .copy(timestampMs = agora - 46 * 60_000)

        assertEquals(46 * 60_000L, idadeObservacaoMs(atrasado, agora))
        assertEquals(0.35f, alphaMarcador(atrasado, agora))
        assertTrue(selecionarMarcadores(listOf(atrasado), ocultarInativos = true, agoraMs = agora).isEmpty())
    }

    @Test
    fun `gps lento de ate 30 min continua ativo e so depois esmaece`() {
        val lento = veiculo("LENTO", -22.9, -43.2, recebidoEmMs = agora).copy(timestampMs = agora - 29 * 60_000)
        assertEquals(1f, alphaMarcador(lento, agora), 0f)
        assertEquals(1, selecionarMarcadores(listOf(lento), ocultarInativos = true, agoraMs = agora).size)

        val inativo = lento.copy(timestampMs = agora - 31 * 60_000)
        assertEquals(0.6f, alphaMarcador(inativo, agora), 0f)
        assertTrue(selecionarMarcadores(listOf(inativo), ocultarInativos = true, agoraMs = agora).isEmpty())
    }

    @Test
    fun `idade soma atraso na chegada e tempo desde o recebimento`() {
        val v = veiculo("V", -22.9, -43.2, recebidoEmMs = agora - 30_000)
            .copy(timestampMs = agora - 50_000)

        assertEquals(50_000L, idadeObservacaoMs(v, agora))
    }

    @Test
    fun `DETRO e ping sem horario ficam so com o recebimento`() {
        val detro = veiculo("D", -22.9, -43.2, recebidoEmMs = agora - 10_000)
            .copy(fonte = Fonte.DETRO, timestampMs = agora - 3 * 60 * 60_000)
        val semHora = veiculo("S", -22.9, -43.2, recebidoEmMs = agora - 10_000).copy(timestampMs = 0)

        assertEquals(10_000L, idadeObservacaoMs(detro, agora))
        assertEquals(10_000L, idadeObservacaoMs(semHora, agora))
    }

    @Test
    fun `tempo da posicao mostra idade do ping em vez da velocidade`() {
        assertEquals("45s", tempoDesdePing(agora - 45_000, agora))
        assertEquals("2 min", tempoDesdePing(agora - 2 * 60_000, agora))
        assertEquals("—", tempoDesdePing(agora - 3_600_000, agora))
    }

    @Test
    fun `sinal atrasado na origem fica ativo enquanto a fonte continua trazendo`() {
        // GPS de 8 min atrás, mas chegou nesta consulta: ativo, opacidade cheia.
        val atrasado = veiculo("C47467", -22.9, -43.3)
            .copy(timestampMs = agora - 8 * 60_000, sinalAtrasado = true)
        // Sem a marca, o GPS é a única medida: 31 min passa do limite de inativo.
        val parado = veiculo("A1", -22.9, -43.3).copy(timestampMs = agora - 31 * 60_000)

        val visiveis = selecionarMarcadores(listOf(atrasado, parado), ocultarInativos = true, agoraMs = agora)
        assertEquals(listOf("C47467"), visiveis.map { it.prefixo })
        assertEquals(1f, alphaMarcador(atrasado, agora), 0f)
    }

    @Test
    fun `sinal atrasado que parou de chegar esmaece e some como os outros`() {
        val base = veiculo("C47467", -22.9, -43.3).copy(timestampMs = agora - 8 * 60_000, sinalAtrasado = true)

        val ha29Min = base.copy(recebidoEmMs = agora - 29 * 60_000)
        assertEquals(1f, alphaMarcador(ha29Min, agora), 0f)

        val ha31Min = base.copy(recebidoEmMs = agora - 30 * 60_000 - 1)
        assertEquals(0.6f, alphaMarcador(ha31Min, agora), 0f)
        assertTrue(selecionarMarcadores(listOf(ha31Min), ocultarInativos = true, agoraMs = agora).isEmpty())
        assertEquals(1, selecionarMarcadores(listOf(ha31Min), ocultarInativos = false, agoraMs = agora).size)

        val ha46Min = base.copy(recebidoEmMs = agora - 45 * 60_000 - 1)
        assertEquals(0.35f, alphaMarcador(ha46Min, agora), 0f)
    }
}
