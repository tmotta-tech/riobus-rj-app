package br.com.riobusrj

import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.util.CoresLinha
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoresLinhaTest {

    @Test
    fun `matiz usa a ordem da selecao`() {
        val linha = LinhaSelecionada.Sppo("100")

        assertEquals(25f, CoresLinha.hueDaSelecao(linha, 0))
        assertEquals(145f, CoresLinha.hueDaSelecao(linha, 1))
        assertEquals(265f, CoresLinha.hueDaSelecao(linha, 2))
        assertEquals(60f, CoresLinha.hueDaSelecao(linha, 3))
        assertEquals(195f, CoresLinha.hueDaSelecao(linha, 4))
    }

    @Test
    fun `dez linhas acompanhadas nunca repetem nem encostam o matiz`() {
        val hues = (0 until 10).map { CoresLinha.hueDoIndice(it) }

        assertEquals(10, hues.toSet().size)
        for (a in hues) for (b in hues) if (a != b) {
            val d = kotlin.math.abs(a - b).let { minOf(it, 360f - it) }
            assertTrue("$a e $b ficam a $d°", d >= 25f)
        }
    }

    @Test
    fun `seis primeiras linhas ficam a pelo menos trinta e cinco graus umas das outras`() {
        val hues = (0 until 6).map { CoresLinha.hueDoIndice(it) }

        for (a in hues) for (b in hues) if (a != b) {
            val d = kotlin.math.abs(a - b).let { minOf(it, 360f - it) }
            assertTrue("$a e $b ficam a $d°", d >= 35f)
        }
    }

    @Test
    fun `paleta saturada do handoff no claro e no escuro`() {
        val claro = CoresLinha.hsvDaSelecao(LinhaSelecionada.Sppo("100"), 0, escuro = false)
        val escuro = CoresLinha.hsvDaSelecao(LinhaSelecionada.Sppo("100"), 0, escuro = true)

        assertEquals(claro[0], escuro[0], 0.001f)
        assertEquals(.88f, claro[1], 0.001f)
        assertEquals(.94f, claro[2], 0.001f)
        assertEquals(.78f, escuro[1], 0.001f)
        assertEquals(1f, escuro[2], 0.001f)
    }

    @Test
    fun `indice negativo usa fallback da propria linha e nao a cor da primeira selecao`() {
        val linha = LinhaSelecionada.Sppo("999")

        assertEquals(-1, br.com.riobusrj.ui.indiceDaLinha(emptyList(), veiculoSemSelecao()))
        assertTrue(CoresLinha.hueDaSelecao(linha, 0) != CoresLinha.hueDaSelecao(linha, -1))
    }

    private fun veiculoSemSelecao() = br.com.riobusrj.data.model.Veiculo(
        prefixo = "X",
        latitude = 0.0,
        longitude = 0.0,
        velocidadeKmh = null,
        timestampMs = 0L,
        linhaCodigo = "999",
        fonte = br.com.riobusrj.data.model.Fonte.SPPO
    )
}
