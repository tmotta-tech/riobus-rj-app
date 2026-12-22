package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.ui.AvenidaTeste.AGORA
import br.com.riobusrj.ui.AvenidaTeste.onibus
import br.com.riobusrj.ui.AvenidaTeste.paradasPorLinha
import br.com.riobusrj.ui.AvenidaTeste.usuario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProximoOnibusTest {

    private fun proximo(vararg veiculos: br.com.riobusrj.data.model.Veiculo, rumos: Map<String, Float> = emptyMap()) =
        proximoOnibus(veiculos.toList(), usuario, paradasPorLinha, emptyMap(), rumos, AGORA)

    @Test
    fun `escolhe o que chega primeiro, nao o mais perto em linha reta`() {
        // B está 400 m mais perto do ponto, mas parado no trânsito a 8 km/h;
        // A chega antes andando a 30 km/h.
        val a = onibus("A", metrosAoNorte = 0.0, rumo = 0f, velocidade = 30.0)
        val b = onibus("B", metrosAoNorte = 400.0, rumo = 0f, velocidade = 8.0)
        assertEquals("A", proximo(a, b)!!.veiculo.prefixo)
    }

    @Test
    fun `onibus indo embora nao aparece`() {
        // Descendo pela faixa leste, já ao sul do usuário: se afasta.
        assertNull(proximo(onibus(metrosAoNorte = 1_000.0, rumo = 180f, metrosALeste = 15.0)))
    }

    @Test
    fun `onibus que ja passou do ponto nao aparece`() {
        assertNull(proximo(onibus(metrosAoNorte = 2_400.0, rumo = 0f)))
    }

    @Test
    fun `sem rumo nenhum nao aparece`() {
        assertNull(proximo(onibus(metrosAoNorte = 0.0, rumo = null)))
    }

    @Test
    fun `rumo tirado das ultimas posicoes resolve a SPPO sem rumo no GPS`() {
        val semRumo = onibus(metrosAoNorte = 0.0, rumo = null)
        val achado = proximo(semRumo, rumos = mapOf(semRumo.chave to 1f))
        assertNotNull(achado)
        assertEquals("S5", achado!!.ponto.parada.stopId)
    }

    @Test
    fun `gps velho, onibus parado e DETRO ficam de fora`() {
        assertNull(proximo(onibus(metrosAoNorte = 0.0, rumo = 0f, idadeMs = 5 * 60_000)))
        assertNull(proximo(onibus(metrosAoNorte = 0.0, rumo = 0f, velocidade = 0.0)))
        assertNull(proximo(onibus(metrosAoNorte = 0.0, rumo = 0f, fonte = Fonte.DETRO)))
    }

    @Test
    fun `linha sem paradas carregadas nao aparece`() {
        assertNull(proximo(onibus(metrosAoNorte = 0.0, rumo = 0f, linha = "999")))
    }

    @Test
    fun `cartao traz minutos, faixa e ponto`() {
        val achado = proximo(onibus(metrosAoNorte = 0.0, rumo = 0f, velocidade = 20.0))!!
        assertEquals(6, achado.minutos)
        assertEquals(faixaDeChegada(6, comMedia = false), achado.faixa)
        assertEquals(40.0, achado.ponto.metrosUsuarioAoPonto, 2.0)
    }

    @Test
    fun `rumo recente vem do deslocamento real`() {
        val metro = 1.0 / 111_195.0
        val subindo = (0..4).map { AmostraPosicao(it * 15_000L, -22.9 + it * 50 * metro, -43.2) }
        assertEquals(0f, rumoRecente(subindo)!!, 1f)

        val tremendo = (0..6).map { AmostraPosicao(it * 15_000L, -22.9 + (it % 2) * 12 * metro, -43.2) }
        assertNull(rumoRecente(tremendo))
        assertTrue(rumoRecente(emptyList()) == null)
    }
}
