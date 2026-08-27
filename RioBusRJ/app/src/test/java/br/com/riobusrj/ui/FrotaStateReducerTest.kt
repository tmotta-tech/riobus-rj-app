package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class FrotaStateReducerTest {

    @Test
    fun `BRT sem rumo nativo nao usa deslocamento para fabricar direcao`() {
        val reducer = FrotaStateReducer { 2_000L }
        val selecao = LinhaSelecionada.Brt("22")
        val primeira = veiculo("901001", -22.9000, -43.2000, Fonte.BRT, "22")
        val segunda = veiculo("901001", -22.9010, -43.2000, Fonte.BRT, "22")
        val estadoInicial = UiState(selecionadas = listOf(selecao))
        val aposPrimeira = reducer.aplicar(
            estadoInicial,
            listOf(Colheita(listOf(primeira), falhou = false, sucessos = listOf(selecao))),
            selecaoDaRodadaAindaAtual = true,
            agora = 1_000L
        ).state

        val aposSegunda = reducer.aplicar(
            aposPrimeira,
            listOf(Colheita(listOf(segunda), falhou = false, sucessos = listOf(selecao))),
            selecaoDaRodadaAindaAtual = true,
            agora = 2_000L
        ).state

        assertEquals(null, aposSegunda.veiculos.getValue("BRT:901001").direcaoGraus)
    }

    private fun veiculo(
        prefixo: String,
        latitude: Double,
        longitude: Double,
        fonte: Fonte,
        linha: String
    ) = Veiculo(
        prefixo = prefixo,
        latitude = latitude,
        longitude = longitude,
        velocidadeKmh = 20.0,
        timestampMs = 1_000L,
        linhaCodigo = linha,
        fonte = fonte,
        recebidoEmMs = 1_000L
    )
}
