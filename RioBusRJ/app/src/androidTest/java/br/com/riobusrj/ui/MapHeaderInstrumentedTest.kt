package br.com.riobusrj.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.ui.theme.RioBusTheme
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertTrue

class MapHeaderInstrumentedTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun mostraTodasAsLinhasSelecionadasEAbreOpcoesPeloHeader() {
        var abriuOpcoes = false
        compose.setContent {
            RioBusTheme(escuro = false) {
                MapHeader(
                    state = CabecalhoState(
                        selecionadas = listOf(
                            LinhaSelecionada.Sppo("100"),
                            LinhaSelecionada.Detro("415T", "CAXIAS - BARRA"),
                            LinhaSelecionada.Brt()
                        )
                    ),
                    onRemover = {},
                    onOpcoes = { abriuOpcoes = true }
                )
            }
        }

        compose.onNodeWithText("100").assertIsDisplayed()
        compose.onNodeWithText("415T").assertIsDisplayed()
        compose.onNodeWithText("BRT").assertIsDisplayed()
        compose.onNodeWithContentDescription("Abrir configurações").assertIsDisplayed().performClick()
        assertTrue(abriuOpcoes)
    }
}
