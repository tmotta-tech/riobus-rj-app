package br.com.riobusrj.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapUiPolicyTest {

    @Test
    fun `acao de localizacao desligada so aparece sem permissao`() {
        assertTrue(mostrarAcaoLocalizacaoDesligada(temPermissao = false))
        assertFalse(mostrarAcaoLocalizacaoDesligada(temPermissao = true))
    }
}
