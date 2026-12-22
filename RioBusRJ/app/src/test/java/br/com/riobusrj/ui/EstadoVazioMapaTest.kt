package br.com.riobusrj.ui

import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.StatusFonte
import org.junit.Assert.assertEquals
import org.junit.Test

class EstadoVazioMapaTest {
    @Test
    fun `erro na fonte selecionada vira falha de consulta`() {
        val mapa = MapaState(selecionadas = listOf(LinhaSelecionada.Sppo("100")))
        val cabecalho = CabecalhoState(
            statusFontes = mapOf(Fonte.SPPO to StatusFonte(EstadoFonte.ERROR))
        )

        assertEquals(EstadoVazioMapa.FALHA_CONSULTA, estadoVazioMapa(mapa, cabecalho))
    }

    @Test
    fun `fonte consultada sem veiculos preserva estado vazio normal`() {
        val mapa = MapaState(selecionadas = listOf(LinhaSelecionada.Brt("50")))
        val cabecalho = CabecalhoState(
            statusFontes = mapOf(Fonte.BRT to StatusFonte(EstadoFonte.EMPTY))
        )

        assertEquals(EstadoVazioMapa.SEM_VEICULOS, estadoVazioMapa(mapa, cabecalho))
    }

    @Test
    fun `erro de fonte nao selecionada nao contamina o cartao`() {
        val mapa = MapaState(selecionadas = listOf(LinhaSelecionada.Sppo("100")))
        val cabecalho = CabecalhoState(
            statusFontes = mapOf(
                Fonte.SPPO to StatusFonte(EstadoFonte.EMPTY),
                Fonte.DETRO to StatusFonte(EstadoFonte.ERROR)
            )
        )

        assertEquals(EstadoVazioMapa.SEM_VEICULOS, estadoVazioMapa(mapa, cabecalho))
    }

    @Test
    fun `sem conexao explicita que a consulta falhou mesmo sem status por fonte`() {
        val mapa = MapaState(selecionadas = listOf(LinhaSelecionada.Detro("415T", "415T")))

        assertEquals(
            EstadoVazioMapa.FALHA_CONSULTA,
            estadoVazioMapa(mapa, CabecalhoState(semConexao = true))
        )
    }
}
