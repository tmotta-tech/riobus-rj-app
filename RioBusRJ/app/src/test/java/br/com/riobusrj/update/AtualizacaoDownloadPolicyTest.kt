package br.com.riobusrj.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AtualizacaoDownloadPolicyTest {

    // ---- decidirResumo ----

    @Test
    fun `sem parcial comeca do zero`() {
        val decisao = AtualizacaoDownloadPolicy.decidirResumo(tamanhoParcial = 0, tamanhoDeclarado = 1_000)
        assertEquals(0L, decisao.offsetBytes)
        assertFalse(decisao.descartarParcial)
    }

    @Test
    fun `parcial negativo eh tratado como inexistente`() {
        val decisao = AtualizacaoDownloadPolicy.decidirResumo(tamanhoParcial = -5, tamanhoDeclarado = 1_000)
        assertEquals(0L, decisao.offsetBytes)
        assertFalse(decisao.descartarParcial)
    }

    @Test
    fun `parcial menor que o declarado retoma do offset`() {
        val decisao = AtualizacaoDownloadPolicy.decidirResumo(tamanhoParcial = 400, tamanhoDeclarado = 1_000)
        assertEquals(400L, decisao.offsetBytes)
        assertFalse(decisao.descartarParcial)
    }

    @Test
    fun `parcial igual ou maior que o declarado descarta e reinicia`() {
        val igual = AtualizacaoDownloadPolicy.decidirResumo(tamanhoParcial = 1_000, tamanhoDeclarado = 1_000)
        assertTrue(igual.descartarParcial)
        assertEquals(0L, igual.offsetBytes)

        val maior = AtualizacaoDownloadPolicy.decidirResumo(tamanhoParcial = 1_500, tamanhoDeclarado = 1_000)
        assertTrue(maior.descartarParcial)
        assertEquals(0L, maior.offsetBytes)
    }

    // ---- excedeuTamanhoDeclarado ----

    @Test
    fun `dentro ou igual ao declarado nao excede`() {
        assertFalse(AtualizacaoDownloadPolicy.excedeuTamanhoDeclarado(bytesEscritosTotal = 999, tamanhoDeclarado = 1_000))
        assertFalse(AtualizacaoDownloadPolicy.excedeuTamanhoDeclarado(bytesEscritosTotal = 1_000, tamanhoDeclarado = 1_000))
    }

    @Test
    fun `acima do declarado excede`() {
        assertTrue(AtualizacaoDownloadPolicy.excedeuTamanhoDeclarado(bytesEscritosTotal = 1_001, tamanhoDeclarado = 1_000))
    }

    // ---- progressoPercentual ----

    @Test
    fun `progresso calcula percentual e fica preso entre 0 e 100`() {
        assertEquals(0, AtualizacaoDownloadPolicy.progressoPercentual(0, 1_000))
        assertEquals(50, AtualizacaoDownloadPolicy.progressoPercentual(500, 1_000))
        assertEquals(100, AtualizacaoDownloadPolicy.progressoPercentual(1_000, 1_000))
        assertEquals(100, AtualizacaoDownloadPolicy.progressoPercentual(1_200, 1_000))
    }

    @Test
    fun `progresso com tamanho declarado invalido nao divide por zero`() {
        assertEquals(0, AtualizacaoDownloadPolicy.progressoPercentual(500, 0))
        assertEquals(0, AtualizacaoDownloadPolicy.progressoPercentual(500, -1))
    }
}
