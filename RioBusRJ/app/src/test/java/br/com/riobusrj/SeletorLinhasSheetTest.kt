package br.com.riobusrj

import br.com.riobusrj.ui.normalizarTermoBusca
import br.com.riobusrj.ui.montarSecoes
import br.com.riobusrj.ui.RotulosBusca
import br.com.riobusrj.ui.UiState
import androidx.compose.ui.graphics.Color
import br.com.riobusrj.data.model.LinhaSelecionada
import org.junit.Assert.assertEquals
import org.junit.Test

class SeletorLinhasSheetTest {

    @Test
    fun `busca ignora acentos e diferenca entre maiusculas e minusculas`() {
        assertEquals(normalizarTermoBusca("NITEROI"), normalizarTermoBusca("Niterói"))
        assertEquals(normalizarTermoBusca("SAO GONCALO"), normalizarTermoBusca("São Gonçalo"))
    }

    @Test
    fun `lista sem busca nao corta catalogo municipal em cinco`() {
        val state = UiState(rotasGtfs = (1..8).associate { it.toString() to "Rota $it" })
        val secoes = montarSecoes(
            busca = "",
            state = state,
            corSppo = Color.Blue,
            corBrt = Color.Green,
            rotulos = RotulosBusca("BRT", "ÔNIBUS DO RIO", "INTERMUNICIPAIS", "BRT Todos", "Todas")
        )
        val municipal = secoes.first { it.nome == "ÔNIBUS DO RIO" }
        assertEquals(8, municipal.itens.size)
        assertEquals("Rota 1", municipal.itens.first { it.sel == LinhaSelecionada.Sppo("1") }.titulo)
    }

    @Test
    fun `busca retorna grupo e titulo de rota pelo destino`() {
        val state = UiState(rotasGtfs = mapOf("415" to "Central - Niterói", "100" to "Centro - Gávea"))
        val secoes = montarSecoes(
            busca = "niteroi", state = state, corSppo = Color.Blue,
            corBrt = Color.Green, rotulos = RotulosBusca("BRT", "ÔNIBUS DO RIO", "INTERMUNICIPAIS", "Todos", "Todos")
        )
        assertEquals("ÔNIBUS DO RIO", secoes.single().nome)
        val rota = secoes.single().itens.first { it.titulo == "Central - Niterói" }
        assertEquals("linha 415", rota.subtitulo)
    }
}
