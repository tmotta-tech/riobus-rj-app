package br.com.riobusrj.alerta

import android.os.SystemClock
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mockStatic

class AtualizacaoAoSairServiceTest {
    @Test
    fun `prazo de 170 segundos usa o tempo decorrido do Android`() {
        mockStatic(SystemClock::class.java).use { relogio ->
            relogio.`when`<Long> { SystemClock.elapsedRealtime() }.thenReturn(5_000L, 174_999L, 175_000L)

            val prazo = PrazoAtualizacaoAoSair()

            assertTrue(prazo.ativo())
            assertFalse(prazo.ativo())
        }
    }
}
