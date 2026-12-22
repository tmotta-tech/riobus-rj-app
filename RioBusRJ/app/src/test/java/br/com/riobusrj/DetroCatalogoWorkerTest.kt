package br.com.riobusrj

import br.com.riobusrj.data.repository.CatalogoRepository
import br.com.riobusrj.data.repository.DetroCatalogoWorker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetroCatalogoWorkerTest {

    @Test
    fun `preserva data e estado vencido da resposta do worker`() {
        val resposta = DetroCatalogoWorker.parsearResposta(
            """{"linhas":[{"id":7,"empresa":1289,"descricao":"100D NITEROI"}],"geradoEm":1234,"catalogoVencido":true}"""
        )

        assertEquals(1_234L, resposta.geradoEm)
        assertTrue(resposta.catalogoVencido)
        assertEquals(listOf("100D"), resposta.linhas.map { it.codigoComercial })
    }

    @Test
    fun `resposta atual continua marcada como fresca`() {
        val resposta = DetroCatalogoWorker.parsearResposta(
            """{"linhas":[],"geradoEm":5678,"catalogoVencido":false}"""
        )

        assertFalse(resposta.catalogoVencido)
        assertEquals(5_678L, resposta.geradoEm)
    }

    @Test
    fun `cache vencido nao ganha uma nova data local`() {
        assertEquals(
            0L,
            CatalogoRepository.instanteCache(
                geradoEm = 1_000L,
                catalogoVencido = true,
                agora = 10_000L
            )
        )
    }

    @Test
    fun `cache fresco usa a data de origem sem aceitar futuro`() {
        assertEquals(
            9_000L,
            CatalogoRepository.instanteCache(
                geradoEm = 9_000L,
                catalogoVencido = false,
                agora = 10_000L
            )
        )
        assertEquals(
            10_000L,
            CatalogoRepository.instanteCache(
                geradoEm = 11_000L,
                catalogoVencido = false,
                agora = 10_000L
            )
        )
    }
}
