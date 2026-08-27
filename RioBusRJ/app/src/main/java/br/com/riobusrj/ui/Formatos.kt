package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.util.GeoUtils
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Formatação compartilhada entre o cartão do mapa e a folha de detalhe. Ficam
 * juntas e sem Compose para que os testes de JVM cubram os casos de borda —
 * ping no futuro, velocidade ausente, veículo sem rumo.
 */

/** Rótulo curto da operadora, como aparece dentro do badge da linha. */
internal fun rotuloOperadora(fonte: Fonte): String = when (fonte) {
    Fonte.SPPO -> "SMTR"
    Fonte.BRT -> "BRT"
}

/** Ponto cardeal abreviado em português (N, NE, L, SE, S, SO, O, NO). */
internal fun pontoCardeal(graus: Float): String {
    val pontos = listOf("N", "NE", "L", "SE", "S", "SO", "O", "NO")
    val normalizado = ((graus % 360f) + 360f) % 360f
    return pontos[((normalizado + 22.5f) / 45f).toInt() % 8]
}

/** "35° NE" — o rumo como número e como direção legível. */
internal fun rumoLegivel(graus: Float?): String =
    graus?.let { "${it.roundToInt() % 360}° ${pontoCardeal(it)}" } ?: "—"

internal fun horaCompleta(ms: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(ms))

internal fun horaCurtaDoDia(ms: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

/** Valor e unidade do tempo desde o último ping — "2" + "s", "4" + "min". */
internal fun idadePing(recebidoEmMs: Long, agoraMs: Long = System.currentTimeMillis()): Pair<String, String>? {
    val segundos = (agoraMs - recebidoEmMs).coerceAtLeast(0) / 1_000
    return when {
        segundos < 60 -> "$segundos" to "s"
        segundos < 3_600 -> "${segundos / 60}" to "min"
        else -> null
    }
}

/** Distância do usuário ao veículo, já arredondada para exibição. */
internal fun distanciaLegivel(
    veiculo: Veiculo,
    usuarioLat: Double?,
    usuarioLon: Double?
): Pair<String, String>? {
    if (usuarioLat == null || usuarioLon == null) return null
    val metros = GeoUtils.distanciaMetros(usuarioLat, usuarioLon, veiculo.latitude, veiculo.longitude)
    return if (metros < 1_000) {
        "${metros.roundToInt()}" to "m"
    } else {
        String.format(Locale.getDefault(), "%.1f", metros / 1_000) to "km"
    }
}

/**
 * Estimativa grosseira de chegada: distância em linha reta sobre a velocidade
 * atual. Sem velocidade útil não há estimativa — melhor um traço do que um
 * número inventado.
 */
internal fun chegadaEstimadaMin(
    veiculo: Veiculo,
    usuarioLat: Double?,
    usuarioLon: Double?
): Int? {
    if (usuarioLat == null || usuarioLon == null) return null
    val velocidade = veiculo.velocidadeKmh ?: return null
    if (velocidade < 3.0) return null
    val metros = GeoUtils.distanciaMetros(usuarioLat, usuarioLon, veiculo.latitude, veiculo.longitude)
    val minutos = (metros / 1_000.0) / velocidade * 60.0
    return minutos.roundToInt().coerceAtLeast(1)
}

/** Título de uma linha quando o catálogo ainda não trouxe o nome. */
internal fun tituloDaLinha(veiculo: Veiculo): String =
    veiculo.linhaNome?.takeIf { it.isNotBlank() } ?: "Linha ${veiculo.linhaCodigo}"
