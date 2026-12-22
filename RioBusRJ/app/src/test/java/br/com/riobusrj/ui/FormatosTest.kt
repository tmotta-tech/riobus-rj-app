package br.com.riobusrj.ui

import br.com.riobusrj.R
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.model.OrigemTracado
import br.com.riobusrj.data.model.PontoGeografico
import br.com.riobusrj.data.model.SegmentoTracado
import br.com.riobusrj.data.model.TracadoFonte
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
        fonte = Fonte.DETRO,
        recebidoEmMs = recebidoEmMs
    )

    @Test
    fun `sem horario do GPS o tempo mostrado e o da consulta`() {
        assertEquals(R.string.metrica_ultimo_ping, rotuloPing(veiculo()))
        assertEquals(R.string.metrica_consulta, rotuloPing(veiculo().copy(timestampMs = 0)))
    }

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
        // DETRO sem velocidade (a origem não informa) usa a típica: ~5,2 km a 20 km/h.
        assertEquals(16, chegadaEstimadaMin(veiculo(lat = -22.8600, velocidade = null), -22.9068, -43.1729))

        val andando = veiculo(lat = -22.8600, velocidade = 30.0)
        val minutos = chegadaEstimadaMin(andando, -22.9068, -43.1729)
        assertEquals(10, minutos)
    }

    @Test
    fun `chegada usa distancia ao longo do tracado quando usuario esta adiante`() {
        val origem = OrigemTracado(TracadoFonte.DETRO, 1536, 123)
        val segmento = SegmentoTracado(
            origem = origem,
            sentido = "ida",
            pontos = listOf(
                PontoGeografico(-22.9000, -43.2000),
                PontoGeografico(-22.9000, -43.1900),
                PontoGeografico(-22.8900, -43.1900)
            )
        )
        val onibus = veiculo(lat = -22.9000, lon = -43.2000, velocidade = 60.0)
            .copy(sentido = "ida")

        assertEquals(
            2,
            chegadaEstimadaMin(onibus, -22.8900, -43.1900, listOf(segmento))
        )
    }

    @Test
    fun `chegada ignora tracado distante e conserva fallback em linha reta`() {
        val segmentoDistante = SegmentoTracado(
            origem = OrigemTracado(TracadoFonte.DETRO, 1536, 123),
            sentido = "ida",
            pontos = listOf(
                PontoGeografico(-21.9000, -42.2000),
                PontoGeografico(-21.8000, -42.1000)
            )
        )
        val andando = veiculo(lat = -22.8600, velocidade = 30.0)

        assertEquals(
            chegadaEstimadaMin(andando, -22.9068, -43.1729),
            chegadaEstimadaMin(andando, -22.9068, -43.1729, listOf(segmentoDistante))
        )
    }

    @Test
    fun `chegada nao usa sentido oposto quando o sentido conhecido esta ausente`() {
        val apenasVolta = SegmentoTracado(
            origem = OrigemTracado(TracadoFonte.DETRO, 1536, 123),
            sentido = "volta",
            pontos = listOf(
                PontoGeografico(-22.9000, -43.2000),
                PontoGeografico(-22.8000, -43.2000)
            )
        )
        val onibus = veiculo(lat = -22.9000, lon = -43.2000, velocidade = 60.0)
            .copy(sentido = "ida", rotaId = 123)
        val fallback = chegadaEstimadaMin(onibus, -22.8900, -43.1900)

        assertEquals(fallback, chegadaEstimadaMin(onibus, -22.8900, -43.1900, listOf(apenasVolta)))
    }

    @Test
    fun `chegada nao mistura geometria de outro id interno`() {
        val rotaErrada = SegmentoTracado(
            origem = OrigemTracado(TracadoFonte.DETRO, 1319, 999),
            sentido = "ida",
            pontos = listOf(
                PontoGeografico(-22.9000, -43.2000),
                PontoGeografico(-22.8500, -43.2000)
            )
        )
        val onibus = veiculo(lat = -22.9000, lon = -43.2000, velocidade = 60.0)
            .copy(sentido = "ida", rotaId = 123)
        val fallback = chegadaEstimadaMin(onibus, -22.8900, -43.1900)

        assertEquals(fallback, chegadaEstimadaMin(onibus, -22.8900, -43.1900, listOf(rotaErrada)))
    }

    @Test
    fun `titulo cai para o codigo quando o catalogo nao tem o nome`() {
        // A regra pura e "usa o nome se existir"; o fallback vive em strings.xml.
        assertNull(nomeDaLinha(veiculo()))
        assertEquals(
            "Niterói × Charitas",
            nomeDaLinha(veiculo().copy(linhaNome = "Niterói × Charitas"))
        )
        assertNull(nomeDaLinha(veiculo().copy(linhaNome = "  ")))
    }

    @Test
    fun `rotulo da operadora acompanha a fonte`() {
        assertEquals("DETRO", rotuloOperadora(Fonte.DETRO))
        assertEquals("SMTR", rotuloOperadora(Fonte.SPPO))
        assertEquals("BRT", rotuloOperadora(Fonte.BRT))
    }
}
