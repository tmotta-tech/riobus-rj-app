package br.com.riobusrj.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val JsonPersistencia = Json { ignoreUnknownKeys = true }

/** Origem do dado. DETRO é fonte NÃO-oficial e pode mudar/cair a qualquer momento. */
public enum class Fonte { DETRO, SPPO, BRT }

data class AppConfigRemota(
    val intervaloMinimoSegundos: Int = 15,
    val gtfsMaxAgeDias: Long = 30,
    val fontesHabilitadas: Set<Fonte> = Fonte.entries.toSet(),
    val mensagem: String? = null,
    /** versionCode mínimo; abaixo dele o app pede para atualizar. 0 = sem mínimo. */
    val versaoMinima: Int = 0,
    /** Funções que o servidor pode desligar sem versão nova do app. */
    val funcoes: FuncoesRemotas = FuncoesRemotas()
)

/** Chaves de função do `/config`; a que faltar na resposta fica ligada. */
data class FuncoesRemotas(
    val projecaoTracado: Boolean = true
)

enum class EstadoFonte { FRESH, EMPTY, STALE, ERROR }

data class StatusFonte(
    val estado: EstadoFonte,
    val observadoEmMs: Long? = null,
    val veiculos: Int = 0,
    /** Maior timestamp de GPS válido presente no snapshot da fonte. */
    val dadosEmMs: Long? = null,
    /** A fonte respondeu, mas sem dizer quando o GPS mediu (o normal no DETRO). */
    val semHorarioGps: Boolean = false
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
    val direcaoGraus: Float? = null,    // nativo no SPPO/BRT; derivado no DETRO
    /** Id interno da rota DETRO quando o Worker consegue determiná-lo. */
    val rotaId: Long? = null,
    // Quando NÓS recebemos o dado. A idade exibida é este campo mais o atraso
    // com que o ping chegou (ver idadeObservacaoMs); o BRT estacionado, que
    // repete dataHora por horas, já é descartado nos parsers.
    val recebidoEmMs: Long = System.currentTimeMillis(),
    /** Desde quando está NESTA posição (worker/cache); null = desconhecido. */
    val paradoDesdeMs: Long? = null,
    /**
     * A origem publica a posição deste ônibus com atraso (SPPO, parte da frota
     * chega com o GPS de 7 a 9 min atrás). Está em serviço, mas a posição é
     * velha: aparece marcado e fica fora de previsão, "Próximo" e avisos.
     */
    val sinalAtrasado: Boolean = false
) {
    /** Chave estável para dedupe/atualização de marcadores no mapa. */
    val chave: String get() = if (fonte == Fonte.DETRO && rotaId != null) {
        "${fonte.name}:$rotaId:$prefixo"
    } else {
        "${fonte.name}:$prefixo"
    }
}

/** Linha do catálogo DETRO (ObterLinhas.php). */
data class LinhaDetro(
    val idInterno: Long,
    val idEmpresa: Int,
    val codigoComercial: String,   // ex.: "417T", "100D"
    val descricao: String,         // ex.: "417T XEREM - BARRA DA TIJUCA SAC"
    val cnpjOperadora: String
)

/** Uma linha selecionada pelo usuário para acompanhar no mapa. */
sealed class LinhaSelecionada {
    abstract val rotulo: String

    /**
     * Identidade da seleção — usada em TODA comparação/dedupe. Não inclui o
     * nome: duas entradas "415T" com descrições diferentes são a MESMA rota.
     */
    val chaveId: String
        get() = when (this) {
            is Detro -> "D:${codigo.trim().uppercase()}:${rotaId.trim().uppercase()}"
            is Sppo -> "S:${codigo.trim().uppercase()}"
            is Brt -> "B:${codigo?.trim()?.uppercase() ?: "*"}"
        }

    /**
     * DETRO por CÓDIGO COMERCIAL, não por linha interna: 415/417 etc. são
     * alimentadas por mais de uma operadora com IDs internos distintos — o
     * passageiro quer a rota inteira. As linhas internas correspondentes são
     * resolvidas contra o catálogo na hora da consulta.
     */
    data class Detro(
        val codigo: String,
        val nome: String,
        val rotaId: String = RotaDetroId.normalizar(nome),
        val idsInternos: Set<Long> = emptySet()
    ) : LinhaSelecionada() {
        override val rotulo get() = codigo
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
            is Detro -> Persistida("detro", codigo, nome, rotaId, idsInternos)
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
                        "detro" -> Detro(
                            valor.codigo,
                            valor.nome.ifBlank { valor.codigo },
                            valor.rotaId.ifBlank {
                                RotaDetroId.normalizar(valor.nome.ifBlank { valor.codigo })
                            },
                            valor.idsInternos
                        )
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
                    "D3" -> Detro(
                        codigo = p[1],
                        nome = p.getOrElse(2) { p[1] },
                        rotaId = p.getOrElse(3) {
                            RotaDetroId.normalizar(p.getOrElse(2) { p[1] })
                        }
                    )
                    "D2" -> Detro(codigo = p[1], nome = p.getOrElse(2) { p[1] })
                    // formato antigo "D|empresa|interno|codigo|desc|cnpj" → migra p/ código
                    "D" -> Detro(codigo = p[3], nome = p.getOrElse(4) { p[3] })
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
        val nome: String = "",
        val rotaId: String = "",
        val idsInternos: Set<Long> = emptySet()
    )
}
