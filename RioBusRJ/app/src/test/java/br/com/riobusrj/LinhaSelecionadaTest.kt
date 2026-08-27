package br.com.riobusrj

import br.com.riobusrj.data.model.LinhaSelecionada
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinhaSelecionadaTest {
    @Test
    fun `json preserva separadores no codigo da linha`() {
        // O DataStore guardava com "|" como separador; JSON existe para que um
        // codigo contendo o separador nao corrompa a lista inteira.
        val original = LinhaSelecionada.Sppo("LECD|132")
        val persistido = original.serializar()

        assertTrue(persistido.startsWith("{"))
        assertEquals(original, LinhaSelecionada.desserializar(persistido))
    }

    @Test
    fun `formato legado continua migrando`() {
        assertEquals(LinhaSelecionada.Sppo("415"), LinhaSelecionada.desserializar("S|415"))
        assertEquals(LinhaSelecionada.Brt("50"), LinhaSelecionada.desserializar("B|50"))
        assertEquals(LinhaSelecionada.Brt(), LinhaSelecionada.desserializar("B|"))
    }
}
