package br.com.riobusrj.update

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AtualizacaoAcoesTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun cancelarPermissaoEVerificacaoAtualizamEstadoSemOutrosEventos() = runTest {
        val banner = MutableStateFlow<Int?>(null)
        val confirmacao = MutableStateFlow<ConfirmacaoDownload?>(null)
        val verificando = MutableStateFlow(false)
        val pedirPermissao = MutableStateFlow(false)
        val mensagem = MutableStateFlow<String?>(null)
        val acoes = observarAcoesAtualizacao(
            banner, confirmacao, verificando, pedirPermissao, mensagem
        ).stateIn(
            backgroundScope,
            SharingStarted.Eagerly,
            AcoesAtualizacao(null, null, false, false, null)
        )

        pedirPermissao.value = true
        runCurrent()
        assertTrue(acoes.value.pedirPermissao)

        pedirPermissao.value = false
        runCurrent()
        assertFalse(acoes.value.pedirPermissao)

        verificando.value = true
        runCurrent()
        assertTrue(acoes.value.verificando)

        verificando.value = false
        runCurrent()
        assertFalse(acoes.value.verificando)
    }
}
