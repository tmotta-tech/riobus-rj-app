package br.com.riobusrj.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NovidadesTest {

    @Test
    fun `quem atualizou de uma versao sem o registro ve as novidades`() {
        assertTrue(deveMostrarNovidades(vista = null, atual = 16, instalacaoNova = false))
    }

    @Test
    fun `instalacao nova nao ve`() {
        assertFalse(deveMostrarNovidades(vista = null, atual = 16, instalacaoNova = true))
    }

    @Test
    fun `aparece uma vez por versao`() {
        assertFalse(deveMostrarNovidades(vista = 16, atual = 16, instalacaoNova = false))
        assertTrue(deveMostrarNovidades(vista = 15, atual = 16, instalacaoNova = false))
    }

    @Test
    fun `versao sem notas atualiza em silencio`() {
        assertNotNull(notasDaVersao(16))
        assertNull(notasDaVersao(17))
    }
}
