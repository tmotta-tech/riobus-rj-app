package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.Veiculo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VelocidadeMediaTest {

    private val inicio = 1_000_000_000L

    /** ~1 m em graus de latitude, na conta equiretangular do GeoUtils. */
    private val metroEmGraus = 1.0 / 111_195.0

    private fun amostra(segundos: Int, metrosAoNorte: Double) =
        AmostraPosicao(inicio + segundos * 1_000L, -22.9 + metrosAoNorte * metroEmGraus, -43.2)

    private fun veiculo(segundos: Int, metrosAoNorte: Double, velocidade: Double? = 0.0) = Veiculo(
        prefixo = "A1",
        latitude = -22.9 + metrosAoNorte * metroEmGraus,
        longitude = -43.2,
        velocidadeKmh = velocidade,
        timestampMs = inicio + segundos * 1_000L,
        linhaCodigo = "100",
        fonte = Fonte.SPPO,
        recebidoEmMs = inicio + segundos * 1_000L
    )

    @Test
    fun `onibus andando a 20 kmh da media perto de 20`() {
        // 20 km/h = 5,56 m/s; um ping a cada 15 s durante 5 min.
        val amostras = (0..20).map { amostra(it * 15, it * 15 * 5.556) }
        assertEquals(20.0, velocidadeMediaKmh(amostras)!!, 0.5)
    }

    @Test
    fun `ruido do gps de onibus parado nao vira velocidade`() {
        // Parado no ponto final, com o GPS pulando ±12 m a cada ping.
        val amostras = (0..20).map { amostra(it * 15, if (it % 2 == 0) 12.0 else -12.0) }
        assertEquals(0.0, velocidadeMediaKmh(amostras)!!, 0.01)
    }

    @Test
    fun `andar devagar no engarrafamento ainda conta`() {
        // 4 km/h: cada ping anda só 17 m, abaixo do passo mínimo, mas o
        // acumulado a partir da âncora passa dele e entra na conta.
        val amostras = (0..20).map { amostra(it * 15, it * 15 * 1.111) }
        val media = velocidadeMediaKmh(amostras)!!
        assertTrue("média $media", media in 3.0..4.5)
    }

    @Test
    fun `menos de 90 s de historico nao da media`() {
        assertNull(velocidadeMediaKmh(listOf(amostra(0, 0.0), amostra(60, 300.0))))
        assertNull(velocidadeMediaKmh(listOf(amostra(0, 0.0))))
    }

    @Test
    fun `media olha so os ultimos 6 minutos`() {
        // Parado por 4 min e depois 5 min a 30 km/h (2,5 km). A janela de 6 min
        // pega só 1 min parado: 2,5 km em 6 min = 25 km/h. Com o histórico
        // inteiro (9 min) daria 16,7 — o trânsito de antes não conta mais.
        val parado = (0..16).map { amostra(it * 15, 0.0) }
        val andando = (1..20).map { amostra(240 + it * 15, it * 15 * 8.333) }
        assertEquals(25.0, velocidadeMediaKmh(parado + andando)!!, 1.0)
    }

    @Test
    fun `registrar o mesmo ping de novo nao altera a media`() {
        val historico = HistoricoPosicoes()
        (0..8).forEach { historico.registrar(listOf(veiculo(it * 15, it * 15 * 5.556))) }
        val antes = historico.registrar(listOf(veiculo(120, 120 * 5.556)))
        val repetido = historico.registrar(listOf(veiculo(120, 120 * 5.556)))
        assertEquals(antes, repetido)
        assertNotNull(antes["SPPO:A1"])
    }

    @Test
    fun `veiculo que sai da frota perde o historico`() {
        val historico = HistoricoPosicoes()
        (0..8).forEach { historico.registrar(listOf(veiculo(it * 15, it * 15 * 5.556))) }
        historico.registrar(emptyList())
        // Volta com um ping só: sem histórico antigo, ainda não há média.
        assertNull(historico.registrar(listOf(veiculo(600, 5_000.0)))["SPPO:A1"])
    }

    @Test
    fun `chegada usa a media quando o ultimo ping e de onibus parado no sinal`() {
        // ~5,2 km até o usuário; o ping diz 0 km/h, a média recente 30 km/h.
        val noSinal = veiculo(0, 0.0, velocidade = 0.0).copy(latitude = -22.8600, longitude = -43.1729)
        assertNull(chegadaEstimadaMin(noSinal, -22.9068, -43.1729))
        assertEquals(10, chegadaEstimadaMin(noSinal, -22.9068, -43.1729, velocidadeMediaKmh = 30.0))
    }

    @Test
    fun `media baixa de onibus preso vence a instantanea otimista`() {
        val embalado = veiculo(0, 0.0, velocidade = 50.0).copy(latitude = -22.8600, longitude = -43.1729)
        assertEquals(6, chegadaEstimadaMin(embalado, -22.9068, -43.1729))
        assertEquals(21, chegadaEstimadaMin(embalado, -22.9068, -43.1729, velocidadeMediaKmh = 15.0))
    }
}
