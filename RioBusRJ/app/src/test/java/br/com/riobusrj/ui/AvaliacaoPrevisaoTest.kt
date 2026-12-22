package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.ui.AvenidaTeste.AGORA
import br.com.riobusrj.ui.AvenidaTeste.onibus
import br.com.riobusrj.ui.AvenidaTeste.paradas
import br.com.riobusrj.ui.AvenidaTeste.paradasPorLinha
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AvaliacaoPrevisaoTest {

    /** Ônibus subindo a avenida a 36 km/h (10 m/s), com o GPS do instante [t]. */
    private fun subindo(metros: Double, t: Long, idadeMs: Long = 0) =
        onibus(metrosAoNorte = metros, rumo = 0f, velocidade = 36.0)
            .copy(timestampMs = t - idadeMs, recebidoEmMs = t - idadeMs)

    @Test
    fun `desconta o trecho andado desde o GPS`() {
        val veiculo = onibus(metrosAoNorte = 0.0, rumo = 0f, idadeMs = 60_000)
        // 18 km/h = 5 m/s; em 60 s andou 300 m.
        assertEquals(700.0, metrosDescontandoIdade(1_000.0, veiculo, 18.0, AGORA), 0.01)
    }

    @Test
    fun `desconto para em 3 min e nunca passa do ponto`() {
        val velho = onibus(metrosAoNorte = 0.0, rumo = 0f, idadeMs = 10 * 60_000)
        assertEquals(1_000.0 - 5.0 * 180, metrosDescontandoIdade(1_000.0, velho, 18.0, AGORA), 0.01)
        assertEquals(0.0, metrosDescontandoIdade(100.0, velho, 18.0, AGORA), 0.01)
    }

    @Test
    fun `minutos com GPS atrasado saem menores`() {
        val atrasado = onibus(metrosAoNorte = 0.0, rumo = 0f, idadeMs = 120_000)
        assertEquals(6, minutosAte(2_000.0, atrasado, 20.0, agoraMs = null))
        assertEquals(4, minutosAte(2_000.0, atrasado, 20.0, AGORA))
    }

    @Test
    fun `paradas adiante no sentido do onibus, sem o ponto final`() {
        val adiante = paradasAdiante(subindo(1_000.0, AGORA), paradas, 0f)
        assertEquals("S3", adiante.first().first.stopId)
        assertEquals(200.0, adiante.first().second, 1.0)
        assertEquals("S9", adiante.last().first.stopId)
    }

    @Test
    fun `sem paradas adiante quando o rumo nao combina com nenhum sentido`() {
        // Rumo leste numa avenida norte–sul: é uma rua transversal.
        val cruzando = onibus(metrosAoNorte = 1_000.0, rumo = 90f)
        assertTrue(paradasAdiante(cruzando, paradas, 90f).isEmpty())
    }

    @Test
    fun `confere a chegada interpolando entre as posicoes antes e depois do ponto`() {
        val avaliador = AvaliadorPrevisoes(alvosMetros = listOf(500.0))
        assertTrue(avaliador.observar(listOf(subindo(0.0, AGORA)), paradasPorLinha, emptyMap(), emptyMap(), AGORA).isEmpty())
        assertEquals(1, avaliador.totalPendentes)

        val t1 = AGORA + 60_000
        assertTrue(avaliador.observar(listOf(subindo(600.0, t1)), paradasPorLinha, emptyMap(), emptyMap(), t1).isEmpty())
        val t2 = AGORA + 90_000
        val registros = avaliador.observar(listOf(subindo(1_000.0, t2)), paradasPorLinha, emptyMap(), emptyMap(), t2)

        // Alvo S2 (800 m), previsto 80 s; passou entre 600 m (60 s) e 1.000 m (90 s): 60 + 30 × 200/400.
        val registro = registros.single()
        assertEquals(800.0, registro.metros, 1.0)
        assertEquals(80, registro.previstoSemDescontoSegundos)
        assertEquals(75, registro.realSegundos)
        assertEquals(Fonte.SPPO, registro.fonte)
    }

    @Test
    fun `previsao com desconto usa a idade do GPS no momento da amostra`() {
        val avaliador = AvaliadorPrevisoes(alvosMetros = listOf(1_000.0))
        avaliador.observar(listOf(subindo(0.0, AGORA, idadeMs = 30_000)), paradasPorLinha, emptyMap(), emptyMap(), AGORA)
        val t1 = AGORA + 60_000
        val registro = avaliador.observar(
            listOf(subindo(1_500.0, t1, idadeMs = 30_000)), paradasPorLinha, emptyMap(), emptyMap(), t1
        ).single()
        // Alvo S3 (1.200 m): sem desconto 120 s; com 30 s × 10 m/s descontados, 90 s.
        assertEquals(120, registro.previstoSemDescontoSegundos)
        assertEquals(90, registro.previstoComDescontoSegundos)
        assertEquals(30, registro.idadeGpsSegundos)
    }

    @Test
    fun `sinal perdido entre antes e depois descarta a amostra`() {
        val avaliador = AvaliadorPrevisoes(alvosMetros = listOf(500.0))
        avaliador.observar(listOf(subindo(0.0, AGORA)), paradasPorLinha, emptyMap(), emptyMap(), AGORA)
        val depois = AGORA + 5 * 60_000
        val registros = avaliador.observar(listOf(subindo(1_000.0, depois)), paradasPorLinha, emptyMap(), emptyMap(), depois)
        assertTrue(registros.isEmpty())
    }

    @Test
    fun `onibus parado nao gera amostra`() {
        val avaliador = AvaliadorPrevisoes()
        val parado = subindo(0.0, AGORA).copy(velocidadeKmh = 0.0)
        avaliador.observar(listOf(parado), paradasPorLinha, emptyMap(), emptyMap(), AGORA)
        assertEquals(0, avaliador.totalPendentes)
    }

    @Test
    fun `csv ida e volta`() {
        val registro = RegistroPrevisao(AGORA, Fonte.BRT, "LECD140", 812.4, 35, 17.25, true, 170, 135, 160)
        val lido = registroPrevisaoDoCsv(registro.paraCsv())!!
        assertEquals(registro.copy(metros = 812.0, velocidadeKmh = 17.3), lido)
        assertEquals(10, CABECALHO_CSV_PREVISAO.split(",").size)
    }

    @Test
    fun `resumo por distancia com vies, erro tipico e faixa`() {
        fun registro(metros: Double, previsto: Int, real: Int) =
            RegistroPrevisao(AGORA, Fonte.SPPO, "100", metros, 0, 20.0, true, previsto, previsto, real)
        val registros = listOf(
            registro(600.0, 120, 180),
            registro(700.0, 120, 120),
            registro(800.0, 120, 60),
            registro(3_000.0, 600, 900)
        )
        val resumo = resumoPrecisao(registros)
        assertEquals(listOf("até 1 km", "2–4 km"), resumo.map { it.rotulo })
        assertEquals(3, resumo[0].chegadas)
        assertEquals(0, resumo[0].comDesconto.vies)
        assertEquals(60, resumo[0].comDesconto.tipico)
        // Faixa de 2 min com média: "2–3" cobre 1:30 a 3:29 — 180 e 120 dentro, 60 fora.
        assertEquals(2.0 / 3, resumo[0].comDesconto.naFaixa, 0.001)
        assertEquals(300, resumo[1].comDesconto.vies)
        assertTrue(textoResumoPrecisao(registros).startsWith("4 chegadas medidas (SPPO 4)"))
    }
}
