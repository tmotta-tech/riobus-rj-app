package br.com.riobusrj.data.model

import kotlinx.serialization.Serializable

data class ParadaLinhaGtfs(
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
    val raioMetros: Int = 500
) {
    val id: String get() = "$linhaId:$stopId"
}
