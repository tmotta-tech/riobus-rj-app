package br.com.riobusrj

import br.com.riobusrj.data.local.ListaLinhasCodec
import br.com.riobusrj.data.local.AlertasCodec
import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.data.model.LinhaSelecionada
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListaLinhasCodecTest {

    @Test
    fun `round trip preserva ordem das linhas`() {
        val linhas = listOf(
            LinhaSelecionada.Sppo("415"),
            LinhaSelecionada.Detro("100D", "Niterói - Candelária"),
            LinhaSelecionada.Brt("50")
        )

        val restauradas = ListaLinhasCodec.decodificar(ListaLinhasCodec.codificar(linhas))

        assertEquals(linhas, restauradas)
    }

    @Test
    fun `conteudo corrompido nao derruba leitura`() {
        assertTrue(ListaLinhasCodec.decodificar("{nao-e-json").isEmpty())
    }

    @Test
    fun `alertas preservam parada linha e raio`() {
        val alerta = AlertaParada("S:100", "100", "P1", "Central", -22.9, -43.19, 750)

        assertEquals(listOf(alerta), AlertasCodec.decodificar(AlertasCodec.codificar(listOf(alerta))))
    }
}
