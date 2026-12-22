package br.com.riobusrj.data.source

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Data de CONTEÚDO do feed GTFS: o `Last-Modified` da resposta do Worker,
 * que reflete quando a Prefeitura publicou o feed — não quando o app baixou.
 *
 * Só reconhece RFC 1123 (`EEE, dd MMM yyyy HH:mm:ss zzz`), o único formato que
 * o Worker envia. Ausente ou fora do formato vira `null`, nunca "agora": uma
 * idade de conteúdo inventada é pior do que não mostrar idade nenhuma.
 */
internal object GtfsHttpDateUtil {
    private const val PADRAO_RFC1123 = "EEE, dd MMM yyyy HH:mm:ss zzz"

    fun parseLastModified(valor: String?): Long? {
        val normalizado = valor?.trim().orEmpty()
        if (normalizado.isEmpty()) return null
        val formato = SimpleDateFormat(PADRAO_RFC1123, Locale.US).apply {
            isLenient = false
            timeZone = TimeZone.getTimeZone("GMT")
        }
        val posicao = ParsePosition(0)
        val data = formato.parse(normalizado, posicao) ?: return null
        if (posicao.index != normalizado.length) return null
        return data.time
    }
}
