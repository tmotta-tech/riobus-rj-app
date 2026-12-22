package br.com.riobusrj.data.model

import kotlinx.serialization.Serializable

public data class ParadaLinhaGtfs(
    val stopId: String,
    val nome: String,
    val latitude: Double,
    val longitude: Double,
    val sequencia: Int,
    val direcaoId: Int?,
    val destino: String,
    val horarioBaseSegundos: Int?
)

data class FaixaHorarioGtfs(
    val direcaoId: Int?,
    val destino: String,
    val inicioSegundos: Int,
    val fimSegundos: Int,
    val intervaloSegundos: Int
)

@Serializable
data class AlertaParada(
    val linhaId: String,
    val linhaCodigo: String,
    val stopId: String,
    val paradaNome: String,
    val latitude: Double,
    val longitude: Double,
    val raioMetros: Int = 500,
    /**
     * DETRO: linhas internas a consultar, como "empresa:idInterno:código".
     * Resolvidas no catálogo ao marcar o lugar, para o aviso com o app
     * fechado não depender da seleção. Vazio em SPPO/BRT e em avisos antigos.
     */
    val detroLinhas: List<String> = emptyList()
) {
    val id: String get() = "$linhaId:$stopId"

    /** Lugar marcado no mapa (DETRO), não uma parada do GTFS. */
    val localMarcado: Boolean get() = stopId.startsWith(PREFIXO_LOCAL)

    companion object {
        const val PREFIXO_LOCAL = "local:"
    }
}

/** Uma linha que passa numa parada, num sentido. */
data class PassagemParada(
    /** Código da linha no GTFS (maiúsculo); o número do catálogo pode ser outro (linha renumerada). */
    val codigo: String,
    val direcaoId: Int?,
    val destino: String
)

/** Uma parada do GTFS com todas as linhas que passam nela. */
data class ParadaComLinhas(
    val stopId: String,
    val nome: String,
    val latitude: Double,
    val longitude: Double,
    val passagens: List<PassagemParada>
) {
    /** Códigos distintos, na ordem em que aparecem. */
    val linhas: List<String> get() = passagens.map(PassagemParada::codigo).distinct()
}
