package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import br.com.riobusrj.data.model.PontoGeografico
import br.com.riobusrj.data.model.Veiculo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Avenida norte–sul de mão dupla: sentido 0 sobe (norte), sentido 1 desce,
 * 15 m a leste. Um ponto a cada 400 m, de 0 a 4 km.
 */
class ChegadaAoPontoTest {

    private val latBase = -22.95
    private val lonBase = -43.18
    private val metroEmGraus = 1.0 / 111_195.0

    private fun lat(metrosAoNorte: Double) = latBase + metrosAoNorte * metroEmGraus
    private fun lon(metrosALeste: Double) = lonBase + metrosALeste * metroEmGraus / kotlin.math.cos(Math.toRadians(latBase))

    private val subindo = (0..10).map { i ->
        ParadaLinhaGtfs("S$i", "Sobe $i", lat(i * 400.0), lonBase, i + 1, 0, "Centro", null)
    }
    private val descendo = (0..10).map { i ->
        ParadaLinhaGtfs("D$i", "Desce $i", lat((10 - i) * 400.0), lon(15.0), i + 1, 1, "Barra", null)
    }
    private val paradas = subindo + descendo

    private fun onibus(metrosAoNorte: Double, rumo: Float?, velocidade: Double = 20.0, metrosALeste: Double = 0.0) =
        Veiculo(
            prefixo = "A1",
            latitude = lat(metrosAoNorte),
            longitude = lon(metrosALeste),
            velocidadeKmh = velocidade,
            timestampMs = 1L,
            linhaCodigo = "100",
            fonte = Fonte.SPPO,
            direcaoGraus = rumo
        )

    /** Usuário na calçada, 40 m a oeste do ponto de 2 km. */
    private val usuario = PontoGeografico(lat(2_000.0), lon(-40.0))

    @Test
    fun `onibus subindo antes do ponto chega pelo percurso`() {
        val ponto = pontoDeEmbarque(onibus(0.0, rumo = 2f), usuario, paradas)
        ponto as PontoDeEmbarque.Adiante
        assertEquals("S5", ponto.parada.stopId)
        assertEquals(2_000.0, ponto.metrosAtePonto, 10.0)
        assertEquals(40.0, ponto.metrosUsuarioAoPonto, 2.0)
    }

    @Test
    fun `onibus no outro sentido nao ganha previsao`() {
        // Mesma avenida, mas descendo: está se afastando do usuário.
        val ponto = pontoDeEmbarque(onibus(0.0, rumo = 178f, metrosALeste = 15.0), usuario, paradas)
        assertTrue(ponto is PontoDeEmbarque.JaPassou)
        assertEquals("D5", ponto!!.parada.stopId)
    }

    @Test
    fun `onibus que ja passou do ponto e avisado`() {
        val ponto = pontoDeEmbarque(onibus(2_400.0, rumo = 0f), usuario, paradas)
        assertTrue(ponto is PontoDeEmbarque.JaPassou)
        assertEquals("S5", ponto!!.parada.stopId)
    }

    @Test
    fun `sem rumo fica o sentido em que o ponto ainda esta adiante`() {
        val ponto = pontoDeEmbarque(onibus(0.0, rumo = null), usuario, paradas)
        ponto as PontoDeEmbarque.Adiante
        assertEquals("S5", ponto.parada.stopId)
    }

    @Test
    fun `sem rumo nao afirma que o onibus ja passou`() {
        // Descendo? Subindo? Sem rumo não dá para saber; melhor não dizer nada.
        assertNull(pontoDeEmbarque(onibus(4_000.0, rumo = null, metrosALeste = 30.0), usuario, subindo))
    }

    @Test
    fun `usuario longe de qualquer ponto nao usa ponto`() {
        val longe = PontoGeografico(lat(2_000.0), lon(-1_500.0))
        assertNull(pontoDeEmbarque(onibus(0.0, rumo = 0f), longe, paradas))
    }

    @Test
    fun `onibus fora do percurso nao usa ponto`() {
        assertNull(pontoDeEmbarque(onibus(0.0, rumo = 0f, metrosALeste = 1_000.0), usuario, paradas))
    }

    @Test
    fun `paradas repetidas por variantes de viagem nao atrapalham`() {
        val ponto = pontoDeEmbarque(onibus(0.0, rumo = 0f), usuario, subindo + subindo + descendo)
        ponto as PontoDeEmbarque.Adiante
        assertEquals(2_000.0, ponto.metrosAtePonto, 10.0)
    }

    @Test
    fun `estimativa conta os minutos ate o ponto`() {
        // 2 km a 20 km/h = 6 min; a linha reta até o usuário daria o mesmo
        // aqui, então o teste confere que o ponto foi escolhido.
        val estimativa = estimativaChegada(
            onibus(0.0, rumo = 0f), usuario.latitude, usuario.longitude, paradas = paradas
        )!!
        assertEquals(6, estimativa.minutos)
        assertEquals("S5", estimativa.ponto!!.parada.stopId)
    }

    @Test
    fun `estimativa usa a media quando existe`() {
        val estimativa = estimativaChegada(
            onibus(0.0, rumo = 0f, velocidade = 50.0), usuario.latitude, usuario.longitude,
            velocidadeMediaKmh = 12.0, paradas = paradas
        )!!
        assertEquals(10, estimativa.minutos)
    }

    @Test
    fun `onibus que ja passou fica sem minutos`() {
        val estimativa = estimativaChegada(
            onibus(2_400.0, rumo = 0f), usuario.latitude, usuario.longitude, paradas = paradas
        )!!
        assertNull(estimativa.minutos)
        assertTrue(estimativa.ponto is PontoDeEmbarque.JaPassou)
    }

    @Test
    fun `sem paradas a estimativa e a de sempre`() {
        val v = onibus(0.0, rumo = 0f)
        val estimativa = estimativaChegada(v, usuario.latitude, usuario.longitude)!!
        assertNull(estimativa.ponto)
        assertEquals(chegadaEstimadaMin(v, usuario.latitude, usuario.longitude), estimativa.minutos)
    }

    @Test
    fun `rotulo muda quando a previsao e ate o ponto`() {
        assertEquals(br.com.riobusrj.R.string.metrica_chegada_ponto, rotuloEta(ateOPonto = true))
        assertEquals(br.com.riobusrj.R.string.metrica_estimativa_teorica, rotuloEta())
    }
}
