package br.com.riobusrj

import br.com.riobusrj.data.network.HttpStatusException
import br.com.riobusrj.data.network.RetryAfterParser
import br.com.riobusrj.data.network.RetryBackoffPolicy
import br.com.riobusrj.data.network.getStringCapped
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.InetSocketAddress
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class RetryPolicyTest {
    @Test
    fun `retry after em segundos vira milissegundos`() {
        assertEquals(12_000L, RetryAfterParser.parse("12", nowMillis = { 1_000L }))
    }

    @Test
    fun `retry after em data HTTP nunca retorna atraso negativo`() {
        assertEquals(
            5_000L,
            RetryAfterParser.parse("Thu, 01 Jan 1970 00:00:10 GMT", nowMillis = { 5_000L })
        )
        assertEquals(0L, RetryAfterParser.parse("Thu, 01 Jan 1970 00:00:04 GMT", nowMillis = { 5_000L }))
        assertNull(RetryAfterParser.parse("nao-e-data", nowMillis = { 5_000L }))
    }

    @Test
    fun `retry after RFC850 interpreta ano de dois digitos na janela do RFC`() {
        val agora = dataHttp("Mon, 21 Sep 2026 12:00:00 GMT")
        val esperado = dataHttp("Sun, 06 Nov 2050 08:49:37 GMT") - agora

        assertEquals(
            esperado,
            RetryAfterParser.parse("Sunday, 06-Nov-50 08:49:37 GMT", nowMillis = { agora })
        )
    }

    @Test
    fun `politica usa exponential com jitter deterministico`() {
        val semJitter = RetryBackoffPolicy(
            initialDelayMillis = 1_000,
            maxDelayMillis = 60_000,
            jitterRatio = 0.2,
            random = { 0.5 }
        )
        assertEquals(1_000L, semJitter.delayMillis(attempt = 0))
        assertEquals(2_000L, semJitter.delayMillis(attempt = 1))

        val minimo = semJitter.copy(random = { 0.0 })
        assertEquals(800L, minimo.delayMillis(attempt = 0))
        assertEquals(1_600L, minimo.delayMillis(attempt = 1))
    }

    @Test
    fun `retry after do servidor e honrado sem jitter`() {
        val policy = RetryBackoffPolicy(
            initialDelayMillis = 1_000,
            maxDelayMillis = 2_000,
            jitterRatio = 0.2,
            random = { 0.0 }
        )
        assertEquals(15_000L, policy.delayMillis(attempt = 0, retryAfterMillis = 15_000L))
    }

    @Test
    fun `retry after absurdo e limitado pelo teto`() {
        val policy = RetryBackoffPolicy(random = { 0.0 })

        assertEquals(10 * 60_000L, policy.delayMillis(attempt = 0, retryAfterMillis = 86_400_000L))
        assertEquals(10 * 60_000L, policy.delayMillis(attempt = 0, retryAfterMillis = Long.MAX_VALUE))
    }

    @Test
    fun `retry after curto nao reduz backoff local maior`() {
        val policy = RetryBackoffPolicy(
            initialDelayMillis = 1_000,
            maxDelayMillis = 60_000,
            jitterRatio = 0.2,
            random = { 0.0 }
        )

        assertEquals(60_000L, policy.delayMillis(attempt = 6, retryAfterMillis = 1_000L))
    }

    @Test
    fun `getStringCapped preserva retry after no erro HTTP`() {
        val server = HttpServer.create(InetSocketAddress(0), 0)
        server.createContext("/worker") { exchange ->
            exchange.responseHeaders.add("Retry-After", "17")
            respond(exchange, 429)
        }
        server.start()
        try {
            val erro = try {
                OkHttpClient().getStringCapped("http://127.0.0.1:${server.address.port}/worker")
                error("a chamada deveria falhar")
            } catch (expected: HttpStatusException) {
                expected
            }
            assertEquals(429, erro.statusCode)
            assertEquals("17", erro.retryAfterHeader)
            assertEquals(17_000L, erro.retryAfterMillis)
        } finally {
            server.stop(0)
        }
    }

    private fun respond(exchange: HttpExchange, status: Int) {
        exchange.sendResponseHeaders(status, -1)
        exchange.close()
    }

    private fun dataHttp(valor: String): Long = SimpleDateFormat(
        "EEE, dd MMM yyyy HH:mm:ss zzz",
        Locale.US
    ).apply {
        isLenient = false
        timeZone = TimeZone.getTimeZone("GMT")
    }.parse(valor)!!.time
}
