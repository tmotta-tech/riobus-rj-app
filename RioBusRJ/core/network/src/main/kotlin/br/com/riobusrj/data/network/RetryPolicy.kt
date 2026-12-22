package br.com.riobusrj.data.network

import java.io.IOException
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.random.Random

/** Erro HTTP que mantém a recomendação Retry-After enviada pelo servidor. */
class HttpStatusException(
    val statusCode: Int,
    val retryAfterHeader: String?,
    nowMillis: Long = System.currentTimeMillis()
) : IOException("HTTP $statusCode") {
    val retryAfterMillis: Long? = RetryAfterParser.parse(retryAfterHeader) { nowMillis }
}

/** Parser dos dois formatos definidos por RFC 9110 para Retry-After. */
internal object RetryAfterParser {
    private const val RFC_850 = "EEEE, dd-MMM-yy HH:mm:ss zzz"
    private val formatos = listOf("EEE, dd MMM yyyy HH:mm:ss zzz", RFC_850, "EEE MMM d HH:mm:ss yyyy")

    fun parse(value: String?, nowMillis: () -> Long): Long? {
        val normalizado = value?.trim().orEmpty()
        if (normalizado.isEmpty()) return null
        val agora = nowMillis()
        normalizado.toLongOrNull()?.let { segundos ->
            if (segundos < 0) return null
            return if (segundos > Long.MAX_VALUE / 1_000) Long.MAX_VALUE else segundos * 1_000
        }

        for (padrao in formatos) {
            val formato = SimpleDateFormat(padrao, Locale.US).apply {
                isLenient = false
                timeZone = TimeZone.getTimeZone("GMT")
                if (padrao == RFC_850) set2DigitYearStart(inicioJanelaAnoDoisDigitos(agora))
            }
            val posicao = ParsePosition(0)
            val data = formato.parse(normalizado, posicao)
            if (data != null && posicao.index == normalizado.length) {
                return (data.time - agora).coerceAtLeast(0L)
            }
        }
        return null
    }

    private fun inicioJanelaAnoDoisDigitos(agora: Long): Date = GregorianCalendar(
        TimeZone.getTimeZone("GMT"),
        Locale.US
    ).apply {
        timeInMillis = agora
        add(Calendar.YEAR, -50)
    }.time
}

/**
 * Backoff puro e determinístico quando o gerador de jitter é injetado.
 * Retry-After é o atraso mínimo pedido pelo servidor e nunca encurta o recuo local.
 */
data class RetryBackoffPolicy(
    val initialDelayMillis: Long = 1_000L,
    val maxDelayMillis: Long = 60_000L,
    val jitterRatio: Double = 0.2,
    val random: () -> Double = { Random.nextDouble() },
    /** Teto para Retry-After: um valor absurdo do servidor não pode desligar a fonte pela sessão inteira. */
    val maxRetryAfterMillis: Long = 10 * 60_000L
) {
    init {
        require(initialDelayMillis >= 0) { "initialDelayMillis não pode ser negativo" }
        require(maxDelayMillis >= initialDelayMillis) {
            "maxDelayMillis deve ser maior ou igual ao atraso inicial"
        }
        require(jitterRatio in 0.0..1.0) { "jitterRatio deve estar entre 0 e 1" }
        require(maxRetryAfterMillis >= 0) { "maxRetryAfterMillis não pode ser negativo" }
    }

    fun delayMillis(attempt: Int, retryAfterMillis: Long? = null): Long {
        require(attempt >= 0) { "attempt não pode ser negativo" }

        val exponencial = (initialDelayMillis.toDouble() * 2.0.pow(attempt.toDouble()))
            .coerceAtMost(maxDelayMillis.toDouble())
        retryAfterMillis?.let {
            return maxOf(exponencial.roundToLong(), it.coerceIn(0L, maxRetryAfterMillis))
        }
        val amostra = random().coerceIn(0.0, 1.0)
        val fator = 1.0 - jitterRatio + (2.0 * jitterRatio * amostra)
        return (exponencial * fator).roundToLong().coerceIn(0L, maxDelayMillis)
    }
}
