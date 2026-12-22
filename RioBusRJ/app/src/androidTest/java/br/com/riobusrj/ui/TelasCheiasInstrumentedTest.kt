package br.com.riobusrj.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import br.com.riobusrj.data.model.LinhaDetro
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.ui.theme.RioBusTheme
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

/** Seletor de linhas e configurações em tela cheia (rodada 4). */
class TelasCheiasInstrumentedTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun seletorMostraBuscaFiltrosEListaPorGrupo() {
        val catalogo = listOf(
            linha(1, 1532, "415T CAXIAS - BARRA"),
            linha(2, 1536, "415T BARRA - CAXIAS"),
            linha(3, 1533, "P135 BARRA DO PIRAI - BARRA MANSA"),
            linha(4, 1473, "P135 RESENDE - ITATIAIA")
        )
        compose.setContent {
            RioBusTheme(escuro = false) {
                TelaSeletorLinhas(state = UiState(catalogoDetro = catalogo), onAlternar = {}, onFechar = {})
            }
        }

        compose.onNodeWithText("Escolher linhas").assertIsDisplayed()
        compose.onNodeWithText("Número, destino ou bairro").assertIsDisplayed()
        compose.onNodeWithText("Intermunicipais").assertIsDisplayed()
        compose.onAllNodesWithText("415T").assertCountEquals(1)
        compose.onAllNodesWithText("P135").assertCountEquals(2)
        compose.onNodeWithText("Voltar ao mapa").assertIsDisplayed()
    }

    @Test
    fun seletorNoLimiteMostraAvisoEContador() {
        val dez = (1..10).map { LinhaSelecionada.Sppo("$it") }
        compose.setContent {
            RioBusTheme(escuro = true) {
                TelaSeletorLinhas(state = UiState(selecionadas = dez), onAlternar = {}, onFechar = {})
            }
        }

        compose.onNodeWithText("10/10").assertIsDisplayed()
        compose.onNodeWithText("Limite de 10 linhas", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Ver 10 linhas no mapa").assertIsDisplayed()
    }

    @Test
    fun configuracoesMostramGruposNaOrdemDeUso() {
        compose.setContent {
            RioBusTheme(escuro = false) {
                TelaConfiguracoes(
                    state = UiState(),
                    atualizacao = br.com.riobusrj.update.AtualizacaoUiState(),
                    acoes = AcoesConfiguracoes(),
                    onFechar = {}
                )
            }
        }

        compose.onNodeWithText("Configurações").assertIsDisplayed()
        compose.onNodeWithText("Sistema").assertIsDisplayed()
        compose.onNodeWithText("15 s").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("30 s").assertIsDisplayed()
        compose.onNodeWithText("60 s").assertIsDisplayed()
        compose.onNodeWithText("Catálogo de linhas").performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText("Mostrar nomes das linhas").assertCountEquals(0)
    }

    @Test
    fun configuracoesExibemLicencasDasTresFamiliasDeFontes() {
        compose.setContent {
            RioBusTheme(escuro = false) {
                TelaConfiguracoes(
                    state = UiState(),
                    atualizacao = br.com.riobusrj.update.AtualizacaoUiState(),
                    acoes = AcoesConfiguracoes(),
                    onFechar = {}
                )
            }
        }

        compose.onNodeWithText("Licenças de código aberto").performScrollTo().performClick()
        compose.onNodeWithText("Manrope · Barlow · JetBrains Mono").assertIsDisplayed()
        compose.onNodeWithText("SIL OPEN FONT LICENSE Version 1.1", substring = true).assertIsDisplayed()
    }

    private fun linha(id: Long, empresa: Int, descricao: String) = LinhaDetro(
        idInterno = id,
        idEmpresa = empresa,
        codigoComercial = descricao.substringBefore(' '),
        descricao = descricao,
        cnpjOperadora = ""
    )

    @Test
    fun avisoDeAtualizacaoProntaInstalaOuDispensa() {
        val instalou = AtomicBoolean(false)
        val dispensou = AtomicBoolean(false)
        compose.setContent {
            RioBusTheme(escuro = false) {
                AvisoAtualizacao(
                    versionName = "2.0.2",
                    notas = null,
                    onInstalar = { instalou.set(true) },
                    onDetalhes = {},
                    onDispensar = { dispensou.set(true) }
                )
            }
        }

        compose.onNodeWithText("Versão 2.0.2 pronta para instalar").assertIsDisplayed()
        compose.onNodeWithText("Instalar").performClick()
        compose.onNodeWithText("Agora não").performClick()
        compose.runOnIdle { check(instalou.get() && dispensou.get()) }
    }
}
