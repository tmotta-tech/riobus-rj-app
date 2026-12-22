package br.com.riobusrj.data.source

import br.com.riobusrj.data.model.LinhaDetro
import br.com.riobusrj.data.model.RotaDetroId

data class GrupoLinhaDetro(
    val codigoComercial: String,
    val nome: String,
    val rotaId: String,
    val linhas: List<LinhaDetro>
)

/** Preserva os códigos oficiais e corrige somente entradas anômalas sem código. */
object DetroNormalizador {

    private val SUFIXOS_SERVICO = setOf("A", "SA", "AC", "SAC", "(RAPIDO)", "RAPIDO")
    private val PADRAO_CODIGO = Regex("^[A-Z]{0,3}\\d+[A-Z]?(?:-[A-Z0-9]+)?$")
    private val PADRAO_NUMERO_VAN = Regex("^\\d+[A-Z]?$")
    private val ESPACOS = Regex("\\s+")

    /** Último agrupamento, pela identidade do catálogo: a busca pede o mesmo a cada tecla. */
    @Volatile private var ultimoAgrupamento: Pair<List<LinhaDetro>, List<GrupoLinhaDetro>>? = null

    fun normalizar(linhas: List<LinhaDetro>): List<LinhaDetro> {
        val preparadas = linhas.map { linha ->
            val explicito = codigoExplicito(linha.descricao)
            if (explicito == null || explicito == linha.codigoComercial) linha
            else linha.copy(codigoComercial = explicito)
        }
        val comCodigo = preparadas.filter { codigoExplicito(it.descricao) != null }

        return preparadas.map { l ->
            val explicito = codigoExplicito(l.descricao)
            var cod = explicito ?: nomeBase(l.descricao)

            // A API às vezes omite o código em uma duplicata da mesma rota.
            if (explicito == null) {
                val alvo = nomeBase(l.descricao)
                comCodigo.firstOrNull { outro ->
                    nomeBase(nomeExibicao(outro)) == alvo
                }?.let { cod = it.codigoComercial.trim().uppercase() }
            }

            if (cod == l.codigoComercial) l else l.copy(codigoComercial = cod)
        }
    }

    /** Extrai um código real; sem código, usa a rota completa como identidade. */
    fun codigoInicial(descricao: String): String =
        codigoExplicito(descricao) ?: nomeBase(descricao)

    fun agruparPorRota(linhas: List<LinhaDetro>): List<GrupoLinhaDetro> {
        ultimoAgrupamento?.let { (catalogo, grupos) -> if (catalogo === linhas) return grupos }
        return agrupar(linhas).also { ultimoAgrupamento = linhas to it }
    }

    private fun agrupar(linhas: List<LinhaDetro>): List<GrupoLinhaDetro> = linhas
        .groupBy { linha ->
            linha.codigoComercial.trim().uppercase() to
                RotaDetroId.normalizar(nomeExibicao(linha))
        }
        .map { (chave, grupo) ->
            GrupoLinhaDetro(
                codigoComercial = chave.first,
                nome = nomeExibicao(grupo.first()),
                rotaId = chave.second,
                linhas = grupo
            )
        }

    private fun codigoExplicito(descricao: String): String? {
        val tokens = descricao.trim().uppercase().split(ESPACOS)
        if (tokens.isEmpty()) return null
        val primeiro = limparCodigo(tokens[0])
        if (primeiro == "VAN" && tokens.size > 1) {
            val numero = limparCodigo(tokens[1])
            if (numero.matches(PADRAO_NUMERO_VAN)) return "VAN $numero"
        }
        return primeiro.takeIf { it.matches(PADRAO_CODIGO) }
    }

    private fun limparCodigo(token: String): String =
        token.filter { it.isLetterOrDigit() || it == '-' }.uppercase()

    fun nomeExibicao(linha: LinhaDetro): String {
        val descricao = linha.descricao.trim()
        val explicito = codigoExplicito(descricao) ?: return descricao
        if (explicito.startsWith("VAN ")) {
            val prefixo = descricao.split(ESPACOS, limit = 3).take(2).joinToString(" ")
            return descricao.removePrefix(prefixo)
                .trimStart { it.isWhitespace() || it == '.' || it == ':' || it == '-' }
        }
        val primeiroToken = descricao.substringBefore(' ')
        val codigoDoToken = limparCodigo(primeiroToken)
        if (codigoDoToken != linha.codigoComercial.trim().uppercase()) return descricao
        return descricao.removePrefix(primeiroToken)
            .trimStart { it.isWhitespace() || it == '.' || it == ':' || it == '-' }
    }

    /** "XEREM - BARRA DA TIJUCA SAC " → "XEREM - BARRA DA TIJUCA" */
    internal fun nomeBase(descricao: String): String {
        val palavras = descricao.trim().uppercase().split(ESPACOS).toMutableList()
        while (palavras.isNotEmpty() && palavras.last() in SUFIXOS_SERVICO) {
            palavras.removeAt(palavras.lastIndex)
        }
        return palavras.joinToString(" ")
    }
}
