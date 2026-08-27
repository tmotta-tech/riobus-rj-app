package br.com.riobusrj

import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.util.CoresLinha
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoresLinhaTest {

    @Test
    fun `matiz usa a ordem da selecao e gira quarenta graus a cada volta`() {
        val linha = LinhaSelecionada.Sppo("100")

        assertEquals(25f, CoresLinha.hueDaSelecao(linha, 0))
        assertEquals(145f, CoresLinha.hueDaSelecao(linha, 1))
        assertEquals(265f, CoresLinha.hueDaSelecao(linha, 2))
        assertEquals(65f, CoresLinha.hueDaSelecao(linha, 3))
        assertEquals(185f, CoresLinha.hueDaSelecao(linha, 4))
    }

    @Test
    fun `cor escura aumenta valor sem mudar o matiz`() {
        val claro = CoresLinha.hsvDaSelecao(LinhaSelecionada.Sppo("100"), 0, escuro = false)
        val escuro = CoresLinha.hsvDaSelecao(LinhaSelecionada.Sppo("100"), 0, escuro = true)

        assertEquals(claro[0], escuro[0], 0.001f)
        assertEquals(claro[1], escuro[1], 0.001f)
        assertTrue(escuro[2] > claro[2])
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
