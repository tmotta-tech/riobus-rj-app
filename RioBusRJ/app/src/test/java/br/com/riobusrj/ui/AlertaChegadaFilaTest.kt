package br.com.riobusrj.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlertaChegadaFilaTest {

    @Test
    fun `mantem todos os alertas simultaneos em ordem`() {
        val fila = AlertaChegadaFila()
        val primeiro = MensagemUi.OnibusChegando("100", "Central")
        val segundo = MensagemUi.OnibusChegando("101", "Carioca")

        fila.adicionar(listOf(primeiro, segundo))
        assertEquals(primeiro, fila.atual())
        assertEquals(primeiro, fila.consumir())
        assertEquals(segundo, fila.atual())
        assertEquals(segundo, fila.consumir())
        assertNull(fila.atual())
    }

    @Test
    fun `alertas de paradas distintas com o mesmo texto continuam eventos distintos`() {
        val primeiro = MensagemUi.OnibusChegando("100", "Central", alertaId = "S:100:P1")
        val segundo = MensagemUi.OnibusChegando("100", "Central", alertaId = "S:100:P2")

        assertNotEquals(primeiro, segundo)
    }

    @Test
    fun `mesmo alerta pendente nao entra duas vezes`() {
        val fila = AlertaChegadaFila()
        val aviso = MensagemUi.OnibusChegando("100", "Central", alertaId = "S:100:P1")

        fila.adicionar(listOf(aviso))
        fila.adicionar(listOf(aviso))

        assertEquals(aviso, fila.consumir())
        assertNull(fila.atual())
    }

    @Test
    fun `alerta desligado sai da fila`() {
        val fila = AlertaChegadaFila()
        val p1 = MensagemUi.OnibusChegando("100", "Central", alertaId = "S:100:P1")
        val p2 = MensagemUi.OnibusChegando("100", "Carioca", alertaId = "S:100:P2")
        fila.adicionar(listOf(p1, p2))

        fila.reter(setOf("S:100:P2"))

        assertEquals(p2, fila.atual())
    }

    @Test
    fun `fila tem teto e preserva o aviso em exibicao`() {
        val fila = AlertaChegadaFila(capacidade = 2)
        val avisos = (1..4).map { MensagemUi.OnibusChegando("100", "P$it", alertaId = "S:100:P$it") }

        fila.adicionar(avisos)

        assertEquals(avisos[0], fila.consumir())
        assertEquals(avisos[3], fila.consumir())
        assertNull(fila.atual())
    }
}
