package br.com.riobusrj

import br.com.riobusrj.data.model.LinhaSelecionada
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinhaSelecionadaTest {
    @Test
    fun `json preserva separadores no nome da rota`() {
        val original = LinhaSelecionada.Detro("415T", "Caxias | Barra")
        val persistido = original.serializar()

        assertTrue(persistido.startsWith("{"))
        assertEquals(original, LinhaSelecionada.desserializar(persistido))
    }

    @Test
    fun `formato legado continua migrando`() {
        val migrada = LinhaSelecionada.desserializar("D2|415T|Caxias - Barra")
        assertEquals("415T", (migrada as LinhaSelecionada.Detro).codigo)
    }
}
