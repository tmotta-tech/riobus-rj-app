package br.com.riobusrj.data.source

/**
 * Parser do routes.txt do GTFS estático do Rio — puro, testável em JVM.
 *
 * O zip completo tem ~25 MB, mas o routes.txt é minúsculo (poucas centenas de
 * linhas). Extraímos SÓ ele do zip em streaming; o resto nem toca a memória.
 *
 * CSV conforme spec GTFS: campos podem vir entre aspas com vírgulas internas
 * e aspas duplicadas ("") como escape. Colunas localizadas pelo cabeçalho —
 * a ordem pode mudar entre versões mensais do arquivo.
 */
object GtfsRoutesParser {

    data class RotaGtfs(
        val routeId: String,
        val shortName: String,   // código que o passageiro conhece (ex.: "100", "22")
        val longName: String     // nome/destino da rota
    )

    fun parse(conteudo: String): List<RotaGtfs> {
        val linhas = conteudo.lineSequence()
            .map { it.trim('\uFEFF', '\r') } // BOM UTF-8 + CRLF do Windows
            .filter { it.isNotBlank() }
            .iterator()
        if (!linhas.hasNext()) return emptyList()

        val header = splitCsv(linhas.next()).map { it.trim().lowercase() }
        val iId = header.indexOf("route_id")
        val iShort = header.indexOf("route_short_name")
        val iLong = header.indexOf("route_long_name")
        if (iId < 0 || iShort < 0) return emptyList()

        val rotas = mutableListOf<RotaGtfs>()
        while (linhas.hasNext()) {
            val campos = splitCsv(linhas.next())
            val id = campos.getOrNull(iId)?.trim().orEmpty()
            val short = campos.getOrNull(iShort)?.trim().orEmpty()
            if (id.isEmpty() || short.isEmpty()) continue
            rotas += RotaGtfs(
                routeId = id,
                shortName = short,
                longName = if (iLong >= 0) campos.getOrNull(iLong)?.trim().orEmpty() else ""
            )
        }
        return rotas
    }

    /** Índice de busca: código (uppercase) → nome da rota. */
    fun indicePorCodigo(rotas: List<RotaGtfs>): Map<String, String> =
        rotas.asSequence()
            .filter { it.longName.isNotBlank() }
            .associate { it.shortName.uppercase() to it.longName }

    /** Split de linha CSV com suporte a aspas e "" escapado. */
    internal fun splitCsv(linha: String): List<String> {
        val out = mutableListOf<String>()
        val atual = StringBuilder()
        var dentroAspas = false
        var i = 0
        while (i < linha.length) {
            val c = linha[i]
            when {
                dentroAspas && c == '"' && i + 1 < linha.length && linha[i + 1] == '"' -> {
                    atual.append('"'); i++ // aspas escapadas
                }
                c == '"' -> dentroAspas = !dentroAspas
                c == ',' && !dentroAspas -> { out += atual.toString(); atual.clear() }
                else -> atual.append(c)
            }
            i++
        }
        out += atual.toString()
        return out
    }
}
