package br.com.riobusrj

import br.com.riobusrj.data.source.GtfsServiceCalendar
import br.com.riobusrj.data.source.calendarioGtfsVencido
import br.com.riobusrj.data.source.fimDeValidadePresumido
import br.com.riobusrj.data.source.programacaoGtfsVencidaEm
import br.com.riobusrj.ui.dataGtfs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class GtfsCalendarioVencidoTest {

    private fun servico(id: String, fim: Int) =
        GtfsServiceCalendar(id, inicioData = 20260801, fimData = fim, diasSemana = setOf(0, 1, 2, 3, 4))

    @Test
    fun `feed com todos os servicos encerrados esta vencido`() {
        val calendarios = mapOf("U" to servico("U", 20260831), "S" to servico("S", 20260915))

        assertTrue(calendarioGtfsVencido(calendarios, emptyMap(), hoje = 20260921))
    }

    @Test
    fun `basta um servico ainda valido`() {
        val calendarios = mapOf("U" to servico("U", 20260831), "S" to servico("S", 20260930))

        assertFalse(calendarioGtfsVencido(calendarios, emptyMap(), hoje = 20260921))
        assertFalse(calendarioGtfsVencido(calendarios, emptyMap(), hoje = 20260930))
    }

    @Test
    fun `data extra de calendar_dates estende a validade, remocao nao`() {
        val calendarios = mapOf("U" to servico("U", 20260831))

        assertFalse(calendarioGtfsVencido(calendarios, mapOf("U" to mapOf(20261001 to 1)), hoje = 20260921))
        assertTrue(calendarioGtfsVencido(calendarios, mapOf("U" to mapOf(20261001 to 2)), hoje = 20260921))
    }

    @Test
    fun `programacao vence no feed_end_date mesmo com calendario ate o ano seguinte`() {
        val calendarios = mapOf("U" to servico("U", 20271231))

        assertNull(programacaoGtfsVencidaEm(20261231, calendarios, emptyMap(), hoje = 20261231))
        assertEquals(20261231, programacaoGtfsVencidaEm(20261231, calendarios, emptyMap(), hoje = 20270101))
        assertNull(programacaoGtfsVencidaEm(null, calendarios, emptyMap(), hoje = 20270101))
        assertEquals(20271231, programacaoGtfsVencidaEm(null, calendarios, emptyMap(), hoje = 20280101))
        assertNull(programacaoGtfsVencidaEm(null, emptyMap(), emptyMap(), hoje = 20280101))
    }

    @Test
    fun `arquivo ja baixado sem validade gravada usa a dos feeds conhecidos de 2026`() {
        fun ms(data: String) = Instant.parse(data).toEpochMilli()

        assertEquals(20261231, fimDeValidadePresumido(ms("2026-08-08T00:56:51Z")))
        assertEquals(20261231, fimDeValidadePresumido(ms("2026-06-10T12:00:00Z")))
        assertNull(fimDeValidadePresumido(ms("2026-12-28T12:00:00Z")))
        assertNull(fimDeValidadePresumido(null))
    }

    @Test
    fun `data do aviso sai no formato brasileiro`() {
        assertEquals("31/12/2026", dataGtfs(20261231))
        assertEquals("05/01/2027", dataGtfs(20270105))
    }

    @Test
    fun `sem calendario nao da para afirmar que venceu`() {
        assertFalse(calendarioGtfsVencido(emptyMap(), emptyMap(), hoje = 20260921))
    }
}
