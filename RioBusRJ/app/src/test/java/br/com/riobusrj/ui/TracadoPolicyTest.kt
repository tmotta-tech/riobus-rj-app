package br.com.riobusrj.ui

import br.com.riobusrj.data.model.LinhaSelecionada
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TracadoPolicyTest {

    @Test
    fun `ate tres linhas com tracado sao desenhadas automaticamente`() {
        val linhas = listOf(
            LinhaSelecionada.Sppo("100"),
            LinhaSelecionada.Sppo("101"),
            LinhaSelecionada.Brt("50")
        )

        assertEquals(linhas, linhasParaDesenhar(linhas, filtroLinhaId = null, habilitado = true))
    }

    @Test
    fun `mais de tres linhas sem filtro nao desenha nenhum tracado`() {
        val linhas = listOf(
            LinhaSelecionada.Sppo("100"),
            LinhaSelecionada.Sppo("101"),
            LinhaSelecionada.Sppo("102"),
            LinhaSelecionada.Sppo("103")
        )

        assertTrue(linhasParaDesenhar(linhas, filtroLinhaId = null, habilitado = true).isEmpty())
    }

    @Test
    fun `limite conta tambem linha acompanhada sem shape`() {
        val linhas = listOf(
            LinhaSelecionada.Sppo("100"),
            LinhaSelecionada.Sppo("101"),
            LinhaSelecionada.Brt("50"),
            LinhaSelecionada.Detro("415T", "Niteroi - Rio")
        )

        assertTrue(linhasParaDesenhar(linhas, filtroLinhaId = null, habilitado = true).isEmpty())
    }

    @Test
    fun `mais de tres linhas desenha apenas a linha filtrada`() {
        val linhas = listOf(
            LinhaSelecionada.Sppo("100"),
            LinhaSelecionada.Sppo("101"),
            LinhaSelecionada.Sppo("102"),
            LinhaSelecionada.Sppo("103")
        )

        assertEquals(
            listOf(linhas[2]),
            linhasParaDesenhar(linhas, filtroLinhaId = linhas[2].chaveId, habilitado = true)
        )
    }

    @Test
    fun `modo todas as linhas desenha acima de tres linhas`() {
        val detro = LinhaSelecionada.Detro("415T", "Niteroi - Rio")
        val linhas = listOf(
            LinhaSelecionada.Sppo("100"),
            LinhaSelecionada.Sppo("101"),
            LinhaSelecionada.Sppo("102"),
            LinhaSelecionada.Brt("50"),
            detro
        )

        assertEquals(
            linhas.filter { it !is LinhaSelecionada.Detro },
            linhasParaDesenhar(linhas, filtroLinhaId = null, habilitado = true, todasAsLinhas = true)
        )
        assertEquals(
            listOf(detro),
            linhasDetroParaDesenhar(linhas, filtroLinhaId = null, habilitado = true, todasAsLinhas = true)
        )
    }

    @Test
    fun `modo todas as linhas nao liga tracados desativados`() {
        val linhas = (100..104).map { LinhaSelecionada.Sppo(it.toString()) }

        assertTrue(linhasParaDesenhar(linhas, null, habilitado = false, todasAsLinhas = true).isEmpty())
    }

    @Test
    fun `preferencia desligada sempre remove os tracados`() {
        val linhas = listOf(LinhaSelecionada.Sppo("100"))

        assertTrue(linhasParaDesenhar(linhas, filtroLinhaId = null, habilitado = false).isEmpty())
    }

    @Test
    fun `troca de filtro remove imediatamente tracado da linha anterior`() {
        val anterior = LinhaSelecionada.Sppo("100")
        val nova = LinhaSelecionada.Sppo("200")
        val atuais = mapOf(
            anterior.chaveId to listOf(-22.9 to -43.2),
            nova.chaveId to listOf(-22.8 to -43.1)
        )

        assertEquals(
            setOf(nova.chaveId),
            reterTracadosSolicitados(atuais, listOf(nova)).keys
        )
    }
}
