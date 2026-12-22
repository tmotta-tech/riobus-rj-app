package br.com.riobusrj.ui

import br.com.riobusrj.data.model.LinhaSelecionada
import java.net.URI

internal object LinhaDeepLinkParser {
    private val codigoValido = Regex("[A-Za-z0-9-]{1,12}")

    fun parse(valor: String): LinhaSelecionada? {
        val uri = runCatching { URI(valor) }.getOrNull() ?: return null
        val rawPath = uri.rawPath.orEmpty().lowercase()
        if ("%2f" in rawPath || "%5c" in rawPath) return null
        val segmentos = uri.path.orEmpty().split('/').filter(String::isNotBlank)
        val (fonte, codigo) = when {
            uri.scheme.equals("riobusrj", true) && uri.host.equals("linha", true) && segmentos.size == 2 -> {
                segmentos[0] to segmentos[1]
            }
            uri.scheme.equals("https", true) && segmentos.size == 3 && segmentos[0].equals("linha", true) -> {
                segmentos[1] to segmentos[2]
            }
            else -> return null
        }
        if (!codigoValido.matches(codigo)) return null
        return when (fonte.lowercase()) {
            "sppo" -> LinhaSelecionada.Sppo(codigo.uppercase())
            "brt" -> LinhaSelecionada.Brt(codigo.uppercase())
            else -> null
        }
    }

    fun criar(linha: LinhaSelecionada): String? {
        val (fonte, codigo) = when (linha) {
            is LinhaSelecionada.Sppo -> "sppo" to linha.codigo
            is LinhaSelecionada.Brt -> "brt" to (linha.codigo ?: return null)
            is LinhaSelecionada.Detro -> return null
        }
        val codigoNormalizado = codigo.trim().uppercase()
        if (!codigoValido.matches(codigoNormalizado)) return null
        return "riobusrj://linha/$fonte/$codigoNormalizado"
    }
}
