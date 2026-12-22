package br.com.riobusrj

import br.com.riobusrj.data.source.GtfsHttpDateUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

/**
 * `Last-Modified` é a data de CONTEÚDO do feed (quando a Prefeitura publicou),
 * usada para a idade exibida na tela. Ausente ou fora do formato RFC 1123
 * precisa virar `null` — nunca "agora", que mostraria uma atualidade falsa.
 */
class GtfsHttpDateUtilTest {

    @Test
    fun `data RFC 1123 valida e convertida para o instante correto em UTC`() {
        val esperado = GregorianCalendar(TimeZone.getTimeZone("GMT")).apply {
            clear()
            set(2026, Calendar.AUGUST, 8, 0, 56, 51)
        }.timeInMillis

        assertEquals(esperado, GtfsHttpDateUtil.parseLastModified("Sat, 08 Aug 2026 00:56:51 GMT"))
    }

    @Test
    fun `cabecalho ausente ou vazio e desconhecido`() {
        assertNull(GtfsHttpDateUtil.parseLastModified(null))
        assertNull(GtfsHttpDateUtil.parseLastModified(""))
        assertNull(GtfsHttpDateUtil.parseLastModified("   "))
    }

    @Test
    fun `texto fora do formato RFC 1123 e desconhecido, nunca vira agora`() {
        assertNull(GtfsHttpDateUtil.parseLastModified("nao é uma data"))
        assertNull(GtfsHttpDateUtil.parseLastModified("2026-08-08"))
        assertNull(GtfsHttpDateUtil.parseLastModified("08/08/2026"))
    }

    @Test
    fun `dia da semana errado para a data e rejeitado (parsing estrito)`() {
        // 08/08/2026 é sábado, não domingo — SimpleDateFormat isLenient=false rejeita.
        assertNull(GtfsHttpDateUtil.parseLastModified("Sun, 08 Aug 2026 00:56:51 GMT"))
    }

    @Test
    fun `lixo apos uma data valida e rejeitado`() {
        assertNull(GtfsHttpDateUtil.parseLastModified("Sat, 08 Aug 2026 00:56:51 GMT e mais coisa"))
    }
}
