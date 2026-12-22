package br.com.riobusrj.data.repository

import br.com.riobusrj.data.network.ParseUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString

/**
 * Linhas renumeradas que o GTFS publicado ainda não conhece.
 *
 * A Prefeitura renumera linhas antes de publicar um GTFS novo: em 05/10/2026
 * os ônibus do 685 rodavam a rota O0685AAA0A, que no GTFS de junho ainda se
 * chama LECD140. Sem isso, quem acompanha o 685 vê os ônibus sem traçado,
 * sem paradas e sem previsão, e a linha LECD140 do catálogo fica vazia.
 *
 * O `route_id` é o mesmo dos dois lados. O Worker publica, a partir da frota
 * ao vivo, qual `route_id` cada serviço está rodando (`/sppo/servicos`); aqui
 * ele vira um apelido serviço → código GTFS.
 */
internal object AliasesSppo {

    @Serializable
    private data class RespostaDto(val servicos: Map<String, List<String>> = emptyMap())

    private val CODIGO = Regex("^(?=.*\\d)[A-Z0-9._/-]{1,24}$")
    private val ROUTE_ID = Regex("^[A-Za-z0-9_-]{1,32}$")
    private const val MAX_SERVICOS = 2_000

    /** Tabela serviço → route_ids da resposta do Worker; null se a resposta não servir. */
    fun parseResposta(raw: String): Map<String, List<String>>? {
        val dto = try {
            ParseUtils.json.decodeFromString<RespostaDto>(ParseUtils.sanitizeJson(raw))
        } catch (_: Exception) {
            return null
        }
        val servicos = dto.servicos.entries.asSequence()
            .mapNotNull { (servico, rotas) ->
                val codigo = servico.trim().uppercase()
                val validas = rotas.map { it.trim() }.filter { ROUTE_ID.matches(it) }.distinct()
                if (CODIGO.matches(codigo) && validas.isNotEmpty()) codigo to validas else null
            }
            .take(MAX_SERVICOS)
            .toMap()
        return servicos.takeIf { it.isNotEmpty() }
    }

    /**
     * Serviço → código GTFS, só para o serviço que o GTFS não conhece e cujas
     * rotas apontam para uma única linha dele. Serviço que o GTFS já tem não
     * ganha apelido: o GTFS manda.
     */
    fun calcular(
        servicos: Map<String, List<String>>,
        codigoPorRouteId: Map<String, String>,
        codigosGtfs: Set<String>
    ): Map<String, String> {
        val conhecidos = codigosGtfs.mapTo(HashSet()) { it.uppercase() }
        return servicos.mapNotNull { (servico, rotas) ->
            val codigo = servico.uppercase()
            if (codigo in conhecidos) return@mapNotNull null
            val destinos = rotas.mapNotNull { codigoPorRouteId[it]?.uppercase() }.distinct()
            val destino = destinos.singleOrNull()?.takeIf { it in conhecidos && it != codigo }
            destino?.let { codigo to it }
        }.toMap()
    }

    /**
     * Índice do catálogo com o número novo no lugar do antigo: o 685 entra com
     * o nome da LECD140, e a LECD140 sai quando nenhum ônibus roda com esse
     * código. Os arquivos do GTFS continuam com o código antigo — o
     * repositório traduz na leitura.
     */
    fun aplicarNoIndice(
        indice: Map<String, String>,
        aliases: Map<String, String>,
        servicosObservados: Set<String>
    ): Map<String, String> {
        if (aliases.isEmpty()) return indice
        val porCodigo = indice.entries.associateBy { it.key.uppercase() }
        val observados = servicosObservados.mapTo(HashSet()) { it.uppercase() }
        val substituidos = aliases.values.filterTo(HashSet()) { it !in observados }
        val saida = LinkedHashMap<String, String>()
        indice.forEach { (codigo, nome) -> if (codigo.uppercase() !in substituidos) saida[codigo] = nome }
        aliases.forEach { (servico, codigo) -> porCodigo[codigo]?.let { saida[servico] = it.value } }
        return saida
    }
}
