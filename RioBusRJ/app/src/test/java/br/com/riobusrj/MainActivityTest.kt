package br.com.riobusrj

import androidx.core.view.WindowInsetsControllerCompat
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify

class MainActivityTest {
    @Test
    fun `tema claro ajusta as duas barras para fundos claros`() {
        val barras = mock(WindowInsetsControllerCompat::class.java)

        barras.aplicarAparenciaBarras(escuro = false)

        verify(barras).isAppearanceLightStatusBars = true
        verify(barras).isAppearanceLightNavigationBars = true
    }

    @Test
    fun `tema escuro ajusta as duas barras para fundos escuros`() {
        val barras = mock(WindowInsetsControllerCompat::class.java)

        barras.aplicarAparenciaBarras(escuro = true)

        verify(barras).isAppearanceLightStatusBars = false
        verify(barras).isAppearanceLightNavigationBars = false
    }
}
