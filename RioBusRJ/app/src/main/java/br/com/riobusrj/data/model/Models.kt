package br.com.riobusrj.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val JsonPersistencia = Json { ignoreUnknownKeys = true }

/** Origem do dado. Ambas são feeds abertos oficiais da Prefeitura do Rio. */
enum class Fonte { SPPO, BRT }

data class AppConfigRemota(
    val intervaloMinimoSegundos: Int = 15,
    val gtfsMaxAgeDias: Long = 30,
    val fontesHabilitadas: Set<Fonte> = Fonte.entries.toSet(),
    val mensagem: String? = null
)

enum class EstadoFonte { FRESH, EMPTY, STALE, ERROR }

data class StatusFonte(
    val estado: EstadoFonte,
    val observadoEmMs: Long? = null,
    val veiculos: Int = 0
)

data class ResultadoWorker(
    val veiculos: List<Veiculo>,
    val falhas: List<String>,
    val statusFontes: Map<Fonte, StatusFonte> = emptyMap()
)

/**
 * Modelo comum normalizado das três APIs (ver seção 4.1 da documentação).
 * Toda normalização (vírgula→ponto, epoch ms, gps aninhado ou raiz) acontece
 * nos parsers — daqui pra frente o app só lida com este tipo.
 */
data class Veiculo(
    val prefixo: String,
    val latitude: Double,
    val longitude: Double,
    val velocidadeKmh: Double?,
    val timestampMs: Long,
    val linhaCodigo: String,
    val linhaNome: String? = null,
    val sentido: String? = null,        // "ida" | "volta" | null
    val fonte: Fonte,
    val direcaoGraus: Float? = null,    // vem nativo nos dois feeds
    // Quando NÓS recebemos o dado. A expiração usa este campo, não o
    // timestampMs do GPS: o BRT devolve dataHora horas defasado para veículos
    // estacionados, e expirar pelo GPS descartava a frota inteira na chegada.
    val recebidoEmMs: Long = System.currentTimeMillis(),
    /** Desde quando está NESTA posição (worker/cache); null = desconhecido. */
    val paradoDesdeMs: Long? = null
) {
    /** Chave estável para dedupe/atualização de marcadores no mapa. */
    val chave: String get() = "${fonte.name}:$prefixo"
}

/** Uma linha selecionada pelo usuário para acompanhar no mapa. */
sealed class LinhaSelecionada {
    abstract val rotulo: String

    /**
     * Identidade da seleção — usada em TODA comparação/dedupe. Não inclui o
     * nome: duas entradas "415T" com descrições diferentes são a MESMA rota.
     */
    val chaveId: String
        get() = when (this) {
            is Sppo -> "S:${codigo.trim().uppercase()}"
            is Brt -> "B:${codigo?.trim()?.uppercase() ?: "*"}"
        }

    /** SPPO filtra no cliente pelo código da linha (ex.: "100", "LECD132"). */
    data class Sppo(val codigo: String) : LinhaSelecionada() {
        override val rotulo get() = codigo
    }

    /** BRT: frota inteira num request; opcionalmente filtrada por linha. */
    data class Brt(val codigo: String? = null) : LinhaSelecionada() {
        override val rotulo get() = codigo?.let { "BRT $it" } ?: "BRT"
    }

    /** JSON evita que nomes contendo separadores corrompam o DataStore. */
    fun serializar(): String = JsonPersistencia.encodeToString(
        when (this) {
            is Sppo -> Persistida("sppo", codigo)
            is Brt -> Persistida("brt", codigo.orEmpty())
        }
    )

    companion object {
        fun desserializar(s: String): LinhaSelecionada? {
            if (s.trimStart().startsWith("{")) {
                return try {
                    val valor = JsonPersistencia.decodeFromString<Persistida>(s)
                    when (valor.tipo) {
                        "sppo" -> Sppo(valor.codigo)
                        "brt" -> Brt(valor.codigo.takeIf(String::isNotBlank))
                        else -> null
                    }
                } catch (_: Exception) {
                    null
                }
            }
            val p = s.split("|")
            return try {
                when (p[0]) {
                    "S" -> Sppo(p[1])
                    "B" -> Brt(p.getOrNull(1)?.takeIf { it.isNotBlank() })
                    else -> null
                }
            } catch (_: Exception) {
                null // entrada corrompida no DataStore não pode derrubar o app
            }
        }
    }

    @Serializable
    private data class Persistida(
        val tipo: String,
        val codigo: String,
        val nome: String = ""
    )
}
