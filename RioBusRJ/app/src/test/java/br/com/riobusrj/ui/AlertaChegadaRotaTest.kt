package br.com.riobusrj.ui

import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.ui.AvenidaTeste.AGORA
import br.com.riobusrj.ui.AvenidaTeste.lat
import br.com.riobusrj.ui.AvenidaTeste.onibus
import br.com.riobusrj.ui.AvenidaTeste.paradasPorLinha
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * O aviso do ponto S5 (sobe, km 2) só pode disparar para ônibus que vão
 * mesmo chegar lá — não para qualquer um no raio de 500 m.
 */
class AlertaChegadaRotaTest {

    private val alerta = AlertaParada(
        linhaId = "S:100",
        linhaCodigo = "100",
        stopId = "S5",
        paradaNome = "Sobe 5",
        latitude = lat(2_000.0),
        longitude = AvenidaTeste.lon(0.0),
        raioMetros = 500
    )

    private fun avaliar(vararg veiculos: Veiculo, dentro: Set<String> = emptySet(), comParadas: Boolean = true) =
        AlertaChegadaPolicy.avaliar(
            listOf(alerta), veiculos.toList(), dentro, agoraMs = AGORA,
            paradasPorLinha = if (comParadas) paradasPorLinha else emptyMap()
        )

    @Test
    fun `onibus vindo no sentido certo a menos de 5 min avisa com os minutos`() {
        // 1,2 km a 20 km/h = 4 min.
        val resultado = avaliar(onibus(metrosAoNorte = 800.0, rumo = 0f))
        assertEquals(listOf(alerta), resultado.novos)
        assertEquals(4, resultado.minutos[alerta.id])
    }

    @Test
    fun `onibus a mais de 5 min ainda nao avisa`() {
        // 2 km a 20 km/h = 6 min.
        assertTrue(avaliar(onibus(metrosAoNorte = 0.0, rumo = 0f)).novos.isEmpty())
    }

    @Test
    fun `onibus no sentido contrario dentro do raio nao avisa`() {
        // A 300 m do ponto, mas descendo pela outra faixa.
        assertTrue(avaliar(onibus(metrosAoNorte = 2_300.0, rumo = 180f, metrosALeste = 15.0)).novos.isEmpty())
    }

    @Test
    fun `onibus que ja passou do ponto nao avisa`() {
        assertTrue(avaliar(onibus(metrosAoNorte = 2_200.0, rumo = 0f)).novos.isEmpty())
    }

    @Test
    fun `onibus numa rua paralela fora do percurso nao avisa`() {
        // 400 m a leste, subindo, a 450 m do ponto: antes disparava pelo raio.
        assertTrue(avaliar(onibus(metrosAoNorte = 1_800.0, rumo = 0f, metrosALeste = 400.0)).novos.isEmpty())
    }

    @Test
    fun `sem rumo nao da para saber o sentido e nao avisa`() {
        assertTrue(avaliar(onibus(metrosAoNorte = 1_800.0, rumo = null)).novos.isEmpty())
    }

    @Test
    fun `rumo tirado das ultimas posicoes permite avisar`() {
        val semRumo = onibus(metrosAoNorte = 1_800.0, rumo = null)
        val resultado = AlertaChegadaPolicy.avaliar(
            listOf(alerta), listOf(semRumo), emptySet(), agoraMs = AGORA,
            paradasPorLinha = paradasPorLinha, rumos = mapOf(semRumo.chave to 0f)
        )
        assertEquals(listOf(alerta), resultado.novos)
    }

    @Test
    fun `onibus parado no transito perto do ponto avisa pela distancia`() {
        val resultado = avaliar(onibus(metrosAoNorte = 1_700.0, rumo = 0f, velocidade = 0.0))
        assertEquals(listOf(alerta), resultado.novos)
        assertTrue(alerta.id !in resultado.minutos)
    }

    @Test
    fun `quem ja avisou nao sai e volta oscilando no limite`() {
        // 6 min: fora para quem entra, mas ainda dentro com a folga de saída.
        val seisMinutos = onibus(metrosAoNorte = 0.0, rumo = 0f)
        val resultado = avaliar(seisMinutos, dentro = setOf(alerta.id))
        assertTrue(alerta.id in resultado.dentro)
        assertTrue(resultado.novos.isEmpty())
    }

    @Test
    fun `sem paradas no GTFS o raio exige ir na direcao do ponto`() {
        val indo = onibus(metrosAoNorte = 1_700.0, rumo = 0f)
        val saindo = onibus(metrosAoNorte = 1_700.0, rumo = 180f)
        assertEquals(listOf(alerta), avaliar(indo, comParadas = false).novos)
        assertTrue(avaliar(saindo, comParadas = false).novos.isEmpty())
    }
}
