package br.com.riobusrj

import br.com.riobusrj.ui.normalizarTermoBusca
import br.com.riobusrj.ui.montarSecoes
import br.com.riobusrj.ui.ordemCodigoLinha
import br.com.riobusrj.ui.nomeLegivel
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
            corDetro = Color.Red,
            corSppo = Color.Blue,
            corBrt = Color.Green,
            rotulos = rotulos()
        )
        val municipal = secoes.first { it.nome == "ÔNIBUS DO RIO" }
        assertEquals(8, municipal.itens.size)
        assertEquals("Rota 1", municipal.itens.first { it.sel == LinhaSelecionada.Sppo("1") }.titulo)
    }

    @Test
    fun `busca retorna grupo e titulo de rota pelo destino`() {
        val state = UiState(rotasGtfs = mapOf("415" to "Central - Niterói", "100" to "Centro - Gávea"))
        val secoes = montarSecoes(
            busca = "niteroi", state = state, corDetro = Color.Red, corSppo = Color.Blue,
            corBrt = Color.Green, rotulos = rotulos()
        )
        assertEquals("ÔNIBUS DO RIO", secoes.single().nome)
        val rota = secoes.single().itens.first { it.titulo == "Central - Niterói" }
        assertEquals("linha 415", rota.subtitulo)
    }

    @Test
    fun `catalogo municipal sai em ordem numerica e nao de texto`() {
        val codigos = listOf("117", "12", "133", "006", "11", "100", "SP805", "6", "LECD", "13")
        val state = UiState(rotasGtfs = codigos.associateWith { "Rota $it" })
        val secoes = montarSecoes(
            busca = "", state = state, corDetro = Color.Red, corSppo = Color.Blue,
            corBrt = Color.Green, rotulos = rotulos()
        )
        val municipal = secoes.first { it.nome == "ÔNIBUS DO RIO" }
        assertEquals(
            listOf("006", "6", "11", "12", "13", "100", "117", "133", "LECD", "SP805"),
            municipal.itens.map { (it.sel as LinhaSelecionada.Sppo).codigo }
        )
    }

    @Test
    fun `codigo intermunicipal com letra ordena pelo numero antes da letra`() {
        val ordenados = listOf("P417", "2417C", "417M", "417C", "417T").sortedWith(ordemCodigoLinha)
        assertEquals(listOf("417C", "417M", "417T", "2417C", "P417"), ordenados)
    }

    @Test
    fun `nome intermunicipal em maiusculas vira caixa de titulo`() {
        assertEquals("Central - Vilar dos Teles", nomeLegivel("CENTRAL - VILAR DOS TELES"))
        assertEquals("Manilha - Niteroi (Via Ponte)", nomeLegivel("MANILHA - NITEROI (VIA PONTE)"))
        assertEquals("B do Pirai - Bacia de Pedra", nomeLegivel("B DO PIRAI - BACIA DE PEDRA"))
        assertEquals("Fundão - UFRJ", nomeLegivel("FUNDÃO - UFRJ"))
        assertEquals("Silvestre - Castelo", nomeLegivel("Silvestre - Castelo"))
    }

    /**
     * Sem defaults em RotulosBusca de proposito: um default que divergisse do
     * texto real deixaria o teste verde afirmando um formato que a tela nao usa
     * — foi o que aconteceu na migracao para strings.xml.
     */
    private fun rotulos() = RotulosBusca(
        brt = "BRT",
        municipal = "ÔNIBUS DO RIO",
        intermunicipal = "INTERMUNICIPAIS",
        brtTodos = "BRT Todos",
        brtTodosDescricao = "Todas",
        brtLinha = { "BRT linha $it" },
        brtLinhaDescricao = { "Somente veículos do BRT $it" },
        linha = { "linha $it" },
        acompanharCodigo = { "Acompanhar linha \"$it\"" },
        semCatalogo = "Nomes disponíveis após baixar o catálogo (Opções)",
        foraDoCatalogo = "Código fora do catálogo",
        intermunicipalSub = { "intermunicipal$it" },
        operadoras = { " · $it operadoras" },
        variantes = { " · $it variantes" }
    )
}
