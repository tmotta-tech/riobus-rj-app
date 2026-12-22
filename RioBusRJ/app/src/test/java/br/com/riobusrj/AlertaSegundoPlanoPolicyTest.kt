package br.com.riobusrj

import br.com.riobusrj.alerta.AlertaSegundoPlanoPolicy
import br.com.riobusrj.data.model.AlertaParada
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertaSegundoPlanoPolicyTest {

    private fun alerta(linhaId: String, codigo: String) =
        AlertaParada(linhaId, codigo, stopId = "P1", paradaNome = "Central", latitude = -22.9, longitude = -43.2)

    @Test
    fun `consulta cobre SPPO e BRT e ignora DETRO`() {
        val consulta = AlertaSegundoPlanoPolicy.consulta(
            listOf(alerta("S:100", "100"), alerta("B:22", "22"), alerta("D:415T:X", "415T"), alerta("S:100", "100"))
        )

        assertEquals(setOf("100"), consulta.sppo)
        assertEquals(setOf("22"), consulta.brtCodigos)
        assertFalse(consulta.brtTodos)
        assertFalse(consulta.vazia)
    }

    @Test
    fun `alerta em BRT todos dispensa codigos especificos`() {
        val consulta = AlertaSegundoPlanoPolicy.consulta(listOf(alerta("B:22", "22"), alerta("B:*", "BRT")))

        assertTrue(consulta.brtTodos)
        assertTrue(consulta.brtCodigos.isEmpty())
    }

    @Test
    fun `so DETRO nao gera consulta`() {
        assertTrue(AlertaSegundoPlanoPolicy.consulta(listOf(alerta("D:415T:X", "415T"))).vazia)
    }

    @Test
    fun `servico encerra depois do prazo maximo`() {
        val inicio = 1_000_000L
        assertTrue(AlertaSegundoPlanoPolicy.deveContinuar(inicio, inicio + 60_000))
        assertFalse(AlertaSegundoPlanoPolicy.deveContinuar(inicio, inicio + AlertaSegundoPlanoPolicy.DURACAO_MAXIMA_MS))
    }

    @Test
    fun `intervalo respeita o minimo`() {
        assertEquals(15_000L, AlertaSegundoPlanoPolicy.intervaloMs(5))
        assertEquals(30_000L, AlertaSegundoPlanoPolicy.intervaloMs(30))
    }
}
