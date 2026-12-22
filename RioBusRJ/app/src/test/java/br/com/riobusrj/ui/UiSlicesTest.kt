package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * O ponto destes testes é recomposição: cada recorte precisa ser IGUAL quando
 * os campos dele não mudaram, senão o `distinctUntilChanged` do ViewModel emite
 * à toa e o ganho evapora sem ninguém perceber.
 */
class UiSlicesTest {

    private fun veiculo(prefixo: String, linha: String, fonte: Fonte = Fonte.SPPO) =
        Veiculo(prefixo, -22.9, -43.2, 20.0, 1L, linha, fonte = fonte, recebidoEmMs = 1L)

    private val base = UiState(
        selecionadas = listOf(LinhaSelecionada.Sppo("100"), LinhaSelecionada.Brt("50")),
        veiculos = mapOf(
            "SPPO:A1" to veiculo("A1", "100"),
            "BRT:B1" to veiculo("B1", "50", Fonte.BRT)
        )
    )

    @Test
    fun `atualizando alternando nao muda o recorte do mapa`() {
        // Este é o caso que motivou o recorte: `atualizando` vira true e false
        // duas vezes por rodada de polling. Enquanto o mapa lia UiState
        // inteiro, cada tick invalidava GoogleMap e marcadores.
        val ligado = base.copy(atualizando = true)
        val desligado = base.copy(atualizando = false)

        assertEquals(ligado.paraMapa(), desligado.paraMapa())
    }

    @Test
    fun `ultimaAtualizacao e statusFontes nao mexem no recorte do mapa`() {
        val depois = base.copy(ultimaAtualizacaoMs = 999L, statusFontes = emptyMap())
        assertEquals(base.paraMapa(), depois.paraMapa())
    }

    @Test
    fun `veiculo que se moveu muda o recorte do mapa`() {
        val movido = base.copy(
            veiculos = base.veiculos + ("SPPO:A1" to veiculo("A1", "100").copy(latitude = -22.95))
        )
        assertNotSame(base.paraMapa(), movido.paraMapa())
        assertTrue(base.paraMapa() != movido.paraMapa())
    }

    @Test
    fun `ligar o transito chega ao recorte do mapa`() {
        // O GoogleMap só lê o recorte do mapa; se a chave ficasse fora dele,
        // ligar o trânsito nas Configurações não mudaria nada na tela.
        val comTransito = base.copy(transitoAtivo = true)
        assertTrue(comTransito.paraMapa().transitoAtivo)
        assertTrue(base.paraMapa() != comTransito.paraMapa())
    }

    @Test
    fun `servidor desliga a projecao mesmo com a opcao ligada`() {
        assertTrue(base.paraMapa().projecaoTracado)
        assertFalse(base.copy(projecaoTracadoRemota = false).paraMapa().projecaoTracado)
        assertFalse(base.copy(projecaoTracado = false).paraMapa().projecaoTracado)
    }

    @Test
    fun `versao abaixo da minima pede atualizacao`() {
        assertFalse(base.paraMensagens(versaoInstalada = 23).atualizacaoObrigatoria)
        assertFalse(base.copy(versaoMinimaRemota = 23).paraMensagens(versaoInstalada = 23).atualizacaoObrigatoria)
        assertTrue(base.copy(versaoMinimaRemota = 24).paraMensagens(versaoInstalada = 23).atualizacaoObrigatoria)
    }

    @Test
    fun `abrir o guia nao mexe no recorte do mapa nem no do cabecalho`() {
        val comGuia = base.copy(linhaGuiaId = "S:100", carregandoGuia = true)

        assertEquals(base.paraMapa(), comGuia.paraMapa())
        assertEquals(base.paraCabecalho(), comGuia.paraCabecalho())
        assertTrue(base.paraGuia() != comGuia.paraGuia())
    }

    @Test
    fun `mensagem nova nao reprocessa a frota`() {
        val comAviso = base.copy(erro = MensagemUi.LimiteLinhas)

        assertEquals(base.paraMapa(), comAviso.paraMapa())
        assertEquals(MensagemUi.LimiteLinhas, comAviso.paraMensagens().erro)
    }

    @Test
    fun `filtro por linha e aplicado uma vez na derivacao`() {
        val filtrado = base.copy(filtroLinhaId = "S:100").paraMapa().filtrado()

        assertEquals(setOf("SPPO:A1"), filtrado.veiculos.keys)
    }

    @Test
    fun `sem filtro a derivacao devolve a mesma instancia, sem alocar mapa novo`() {
        // Era aqui que estava o desperdício: `state.copy(veiculos = filterValues{})`
        // rodava no corpo do composable, sem remember.
        val mapa = base.paraMapa()
        assertSame(mapa, mapa.filtrado())
    }

    @Test
    fun `atividade observa somente tema e carregamento da selecao`() {
        val polling = base.copy(atualizando = true, ultimaAtualizacaoMs = 999L)
        assertEquals(base.paraApp(), polling.paraApp())

        assertTrue(base.paraApp() != base.copy(tema = "escuro").paraApp())
        assertTrue(base.paraApp() != base.copy(selecaoCarregada = true).paraApp())
    }
}
