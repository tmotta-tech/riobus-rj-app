package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.Veiculo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormatosTest {

    private val agora = 1_000_000_000L

    private fun veiculo(
        lat: Double = -22.9068,
        lon: Double = -43.1729,
        velocidade: Double? = 34.0,
        recebidoEmMs: Long = agora
    ) = Veiculo(
        prefixo = "D53012",
        latitude = lat,
        longitude = lon,
        velocidadeKmh = velocidade,
        timestampMs = agora,
        linhaCodigo = "415T",
        fonte = Fonte.SPPO,
        recebidoEmMs = recebidoEmMs
    )

    @Test
    fun `rumo vira grau mais ponto cardeal`() {
        assertEquals("0° N", rumoLegivel(0f))
        assertEquals("35° NE", rumoLegivel(35f))
        assertEquals("180° S", rumoLegivel(180f))
        assertEquals("270° O", rumoLegivel(270f))
        assertEquals("—", rumoLegivel(null))
    }

    @Test
    fun `ponto cardeal cobre a virada dos 360 graus`() {
        assertEquals("N", pontoCardeal(350f))
        assertEquals("N", pontoCardeal(370f))
        assertEquals("NO", pontoCardeal(-45f))
    }

    @Test
    fun `idade do ping troca de segundos para minutos e desiste depois de uma hora`() {
        assertEquals("2" to "s", idadePing(agora - 2_000, agora))
        assertEquals("4" to "min", idadePing(agora - 4 * 60_000, agora))
        assertNull(idadePing(agora - 3_600_000, agora))
    }

    @Test
    fun `ping com timestamp no futuro nao vira numero negativo`() {
        assertEquals("0" to "s", idadePing(agora + 60_000, agora))
    }

    @Test
    fun `distancia usa metros abaixo de um quilometro`() {
        // ~200 m ao norte
        val perto = veiculo(lat = -22.9050)
        assertEquals("m", distanciaLegivel(perto, -22.9068, -43.1729)?.second)
        val longe = veiculo(lat = -22.8600)
        assertEquals("km", distanciaLegivel(longe, -22.9068, -43.1729)?.second)
    }

    @Test
    fun `sem posicao do usuario nao ha distancia nem chegada`() {
        assertNull(distanciaLegivel(veiculo(), null, null))
        assertNull(chegadaEstimadaMin(veiculo(), null, null))
    }

    @Test
    fun `chegada exige velocidade util`() {
        val parado = veiculo(lat = -22.8600, velocidade = 0.0)
        assertNull(chegadaEstimadaMin(parado, -22.9068, -43.1729))
        assertNull(chegadaEstimadaMin(veiculo(lat = -22.8600, velocidade = null), -22.9068, -43.1729))

        val andando = veiculo(lat = -22.8600, velocidade = 30.0)
        val minutos = chegadaEstimadaMin(andando, -22.9068, -43.1729)
        assertEquals(10, minutos)
    }

    @Test
    fun `titulo cai para o codigo quando o catalogo nao tem o nome`() {
        assertEquals("Linha 415T", tituloDaLinha(veiculo()))
        assertEquals(
            "Niterói × Charitas",
            tituloDaLinha(veiculo().copy(linhaNome = "Niterói × Charitas"))
        )
        assertEquals("Linha 415T", tituloDaLinha(veiculo().copy(linhaNome = "  ")))
    }

    @Test
    fun `rotulo da operadora acompanha a fonte`() {
        assertEquals("SMTR", rotuloOperadora(Fonte.SPPO))
        assertEquals("BRT", rotuloOperadora(Fonte.BRT))
    }
}
