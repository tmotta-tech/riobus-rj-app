package br.com.riobusrj.ui

import androidx.compose.ui.graphics.Color
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.source.DetroNormalizador
import br.com.riobusrj.data.source.GrupoLinhaDetro
import java.text.Normalizer

/*
 * Busca no catálogo de linhas: funções puras usadas pela tela do seletor
 * (TelaSeletorLinhas) e testadas em JVM.
 */

internal data class ItemBusca(
    val sel: LinhaSelecionada,
    val titulo: String,
    val subtitulo: String,
    val cor: Color,
    /** Código digitado que não existe no catálogo — item pontilhado. */
    val foraDoCatalogo: Boolean = false
)

internal data class SecaoBusca(val nome: String, val itens: List<ItemBusca>)
/**
 * Textos que [montarSecoes] precisa. Ela é função pura e testada em JVM, então
 * não pode resolver recurso sozinha — quem compõe resolve e passa para cá.
 */
internal data class RotulosBusca(
    val brt: String, val municipal: String, val intermunicipal: String,
    val brtTodos: String, val brtTodosDescricao: String,
    val brtLinha: (String) -> String,
    val brtLinhaDescricao: (String) -> String,
    val linha: (String) -> String,
    val acompanharCodigo: (String) -> String,
    val semCatalogo: String,
    val foraDoCatalogo: String,
    val intermunicipalSub: (String) -> String,
    val operadoras: (Int) -> String,
    val variantes: (Int) -> String
)

private val MARCAS_DIACRITICAS = Regex("\\p{M}+")

/**
 * A busca normaliza o catálogo inteiro (centenas de rotas e linhas DETRO) a
 * cada tecla; os nomes são sempre os mesmos, então o resultado fica guardado.
 * O teto só existe para o termo digitado não crescer o cache sem fim.
 */
private const val MAX_TERMOS_NORMALIZADOS = 8_192
private val termosNormalizados = java.util.concurrent.ConcurrentHashMap<String, String>()

internal fun normalizarTermoBusca(valor: String): String {
    termosNormalizados[valor]?.let { return it }
    val normalizado = Normalizer.normalize(valor.trim().uppercase(), Normalizer.Form.NFD)
        .replace(MARCAS_DIACRITICAS, "")
    if (termosNormalizados.size >= MAX_TERMOS_NORMALIZADOS) termosNormalizados.clear()
    termosNormalizados[valor] = normalizado
    return normalizado
}

/** "417C" → ["417", "C"]: trechos de dígitos e de não dígitos, sem regex (roda em cada comparação da ordenação). */
private fun trechosCodigo(codigo: String): List<String> {
    if (codigo.isEmpty()) return emptyList()
    val trechos = ArrayList<String>(4)
    var inicio = 0
    for (i in 1..codigo.length) {
        if (i == codigo.length || codigo[i].isDigit() != codigo[i - 1].isDigit()) {
            trechos += codigo.substring(inicio, i)
            inicio = i
        }
    }
    return trechos
}

private val PALAVRA = Regex("\\p{L}+")

/**
 * Ordem de código de linha como alguém leria: 11, 12, 100, 117 — e não
 * 117, 12, 13 da ordem de texto. Trechos numéricos comparam pelo valor
 * (empate: "006" antes de "6"), e número vem antes de letra, de modo que
 * 417C < 417M < 2417C < P417.
 */
internal val ordemCodigoLinha: Comparator<String> = Comparator { a, b ->
    val ta = trechosCodigo(a.uppercase())
    val tb = trechosCodigo(b.uppercase())
    for (i in 0 until minOf(ta.size, tb.size)) {
        val x = ta[i]
        val y = tb[i]
        val xNum = x[0].isDigit()
        val yNum = y[0].isDigit()
        val c = when {
            xNum && yNum -> {
                // Sem zeros à esquerda, mais dígitos é maior; mesmo tamanho, compara como texto.
                val xs = x.trimStart('0')
                val ys = y.trimStart('0')
                when {
                    xs.length != ys.length -> xs.length.compareTo(ys.length)
                    xs != ys -> xs.compareTo(ys)
                    else -> y.length.compareTo(x.length)
                }
            }
            xNum -> -1
            yNum -> 1
            else -> x.compareTo(y)
        }
        if (c != 0) return@Comparator c
    }
    ta.size.compareTo(tb.size)
}

/** Siglas que continuam em maiúsculas quando o nome vira caixa de título. */
private val SIGLAS = setOf("BRT", "UFRJ", "UERJ", "CEASA", "CEDAE", "INSS", "BNH", "IAPI", "IAPC", "SESC", "SENAI", "VLT")
private val PARTICULAS = setOf("DE", "DA", "DO", "DAS", "DOS", "E", "VIA", "EM", "NA", "NO")

/**
 * O catálogo DETRO vem todo em maiúsculas ("CENTRAL - VILAR DOS TELES") e
 * o municipal em caixa de título. Nomes só com maiúsculas passam para
 * "Central - Vilar dos Teles"; os que já têm minúsculas ficam como estão.
 * Palavra sem vogal (RJ, BR) e siglas conhecidas não mudam.
 */
internal fun nomeLegivel(nome: String): String {
    if (nome.none { it.isLowerCase() }) {
        var primeira = true
        return PALAVRA.replace(nome) { m ->
            val palavra = m.value
            val inicioDeFrase = primeira || m.range.first > 0 && nome[m.range.first - 1] == '('
            primeira = false
            when {
                palavra in SIGLAS || palavra.none { it in "AEIOUÁÉÍÓÚÂÊÔÃÕÀ" } -> palavra
                palavra in PARTICULAS && !inicioDeFrase -> palavra.lowercase()
                else -> palavra.lowercase().replaceFirstChar { it.titlecase() }
            }
        }
    }
    return nome
}

internal fun textoBadge(sel: LinhaSelecionada): String =
    if (sel is LinhaSelecionada.Brt && sel.codigo == null) "TODOS" else sel.rotulo

internal fun montarSecoes(
    busca: String,
    state: UiState,
    corDetro: Color,
    corSppo: Color,
    corBrt: Color,
    rotulos: RotulosBusca
): List<SecaoBusca> {
    val q = normalizarTermoBusca(busca)
    val secoes = mutableListOf<SecaoBusca>()

    val brtVisivel = q.isBlank() || "BRT".contains(q) || q.startsWith("BRT") ||
        "TRANSOESTE TRANSCARIOCA TRANSOLIMPICA".contains(q)
    val itensBrt = mutableListOf<ItemBusca>()
    if (brtVisivel) itensBrt += ItemBusca(LinhaSelecionada.Brt(), rotulos.brtTodos, rotulos.brtTodosDescricao, corBrt)
    val codigoBrt = q.removePrefix("BRT").trim()
    if (codigoBrt.isNotBlank() && codigoBrt.length <= 4 && codigoBrt.all { it.isDigit() }) {
        itensBrt += ItemBusca(
            LinhaSelecionada.Brt(codigoBrt), rotulos.brtLinha(codigoBrt),
            rotulos.brtLinhaDescricao(codigoBrt), corBrt
        )
    }
    if (itensBrt.isNotEmpty()) secoes += SecaoBusca(rotulos.brt, itensBrt)

    val municipais = state.rotasGtfs.entries
        .filter { q.isBlank() || normalizarTermoBusca(it.key).startsWith(q) || normalizarTermoBusca(it.value).contains(q) }
        .sortedWith(compareBy(ordemCodigoLinha) { it.key })
        .let { if (q.isBlank()) it else it.take(30) }
    val itensMunicipais = municipais
        .map { (cod, nome) -> ItemBusca(LinhaSelecionada.Sppo(cod), nome, rotulos.linha(cod), corSppo) }
        .toMutableList()
    val ehCodigoDetro = state.catalogoDetro.any { normalizarTermoBusca(it.codigoComercial) == q }
    val pareceCodigo = q.isNotBlank() && q.length <= 12 && q.none { it.isWhitespace() }
    if (pareceCodigo && !ehCodigoDetro && municipais.none { it.key == q }) {
        itensMunicipais += ItemBusca(
            sel = LinhaSelecionada.Sppo(q),
            titulo = rotulos.acompanharCodigo(q),
            subtitulo = if (state.rotasGtfs.isEmpty()) {
                rotulos.semCatalogo
            } else {
                rotulos.foraDoCatalogo
            },
            cor = corSppo,
            foraDoCatalogo = true
        )
    }
    if (itensMunicipais.isNotEmpty()) secoes += SecaoBusca(rotulos.municipal, itensMunicipais)

    val gruposDetro = DetroNormalizador.agruparPorRota(state.catalogoDetro)
        .filter {
            q.isBlank() || normalizarTermoBusca(it.codigoComercial).startsWith(q) ||
                it.linhas.any { linha -> normalizarTermoBusca(linha.descricao).contains(q) }
        }
        .sortedWith(
            compareBy<GrupoLinhaDetro> { q.isNotBlank() && !it.codigoComercial.uppercase().startsWith(q) }
                .thenBy(ordemCodigoLinha) { it.codigoComercial }
                .thenBy { it.nome }
        )
        .let { if (q.isBlank()) it else it.take(30) }
    if (gruposDetro.isNotEmpty()) {
        secoes += SecaoBusca(rotulos.intermunicipal, gruposDetro.map { grupo ->
            val empresas = grupo.linhas.map { it.idEmpresa }.distinct().size
            val extra = when {
                empresas > 1 -> rotulos.operadoras(empresas)
                grupo.linhas.size > 1 -> rotulos.variantes(grupo.linhas.size)
                else -> ""
            }
            ItemBusca(
                LinhaSelecionada.Detro(
                    grupo.codigoComercial,
                    grupo.nome,
                    grupo.rotaId,
                    grupo.linhas.map { it.idInterno }.toSet()
                ),
                nomeLegivel(grupo.nome), rotulos.intermunicipalSub(extra), corDetro
            )
        })
    }
    return secoes
}
