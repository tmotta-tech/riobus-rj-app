package br.com.riobusrj.ui

import androidx.annotation.StringRes
import br.com.riobusrj.R

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.model.PontoGeografico
import br.com.riobusrj.data.model.SegmentoTracado
import br.com.riobusrj.util.GeoUtils
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.cos
import kotlin.math.sqrt

@StringRes
internal fun rotuloEta(ateOPonto: Boolean = false): Int =
    if (ateOPonto) R.string.metrica_chegada_ponto else R.string.metrica_estimativa_teorica

/**
 * Formatação compartilhada entre o cartão do mapa e a folha de detalhe. Ficam
 * juntas e sem Compose para que os testes de JVM cubram os casos de borda —
 * ping no futuro, velocidade ausente, veículo sem rumo.
 */

/** Rótulo curto da operadora, como aparece dentro do badge da linha. */
internal fun rotuloOperadora(fonte: Fonte): String = when (fonte) {
    Fonte.DETRO -> "DETRO"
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

/** Sem o horário do GPS só se sabe quando a consulta foi feita, não quando a posição foi medida. */
@StringRes
internal fun rotuloPing(veiculo: Veiculo): Int =
    if (veiculo.timestampMs > 0) R.string.metrica_ultimo_ping else R.string.metrica_consulta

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
 * Estimativa de chegada: distância pelo traçado (ou em linha reta, sem ele)
 * sobre a velocidade. Usa a média real dos últimos minutos quando o histórico
 * já permite, e só na falta dela a velocidade instantânea do último ping. Sem
 * velocidade útil não há estimativa — melhor um traço do que um número
 * inventado.
 */
internal fun chegadaEstimadaMin(
    veiculo: Veiculo,
    usuarioLat: Double?,
    usuarioLon: Double?,
    segmentos: List<SegmentoTracado> = emptyList(),
    velocidadeMediaKmh: Double? = null,
    agoraMs: Long? = null
): Int? {
    if (usuarioLat == null || usuarioLon == null) return null
    val velocidade = velocidadeParaPrevisao(veiculo, velocidadeMediaKmh) ?: return null
    val metros = distanciaAdianteNoTracado(
        veiculo = veiculo,
        usuario = PontoGeografico(usuarioLat, usuarioLon),
        segmentos = segmentos
    ) ?: GeoUtils.distanciaMetros(usuarioLat, usuarioLon, veiculo.latitude, veiculo.longitude)
    return minutosAte(metros, veiculo, velocidade, agoraMs)
}

/**
 * A origem não informa a velocidade dos ônibus do DETRO (vem null). Até o
 * histórico de posições dar a média real (~2 min, com uma posição por minuto),
 * a previsão do DETRO usa uma velocidade típica — e, sem média, a faixa de
 * minutos sai larga. Ônibus parado não cai aqui: a média dele existe e é baixa.
 */
internal const val VELOCIDADE_TIPICA_DETRO_KMH = 20.0

/** Velocidade para prever a chegada: média real, depois a do GPS, depois a típica do DETRO. */
internal fun velocidadeParaPrevisao(veiculo: Veiculo, velocidadeMediaKmh: Double?): Double? {
    if (velocidadeMediaKmh != null) return velocidadeMediaKmh.takeIf { it >= 3.0 }
    veiculo.velocidadeKmh?.let { return it.takeIf { v -> v >= 3.0 } }
    return if (veiculo.fonte == Fonte.DETRO) VELOCIDADE_TIPICA_DETRO_KMH else null
}

internal fun minutosPara(metros: Double, velocidadeKmh: Double): Int =
    ((metros / 1_000.0) / velocidadeKmh * 60.0).roundToInt().coerceAtLeast(1)

/**
 * O GPS chega atrasado — na SPPO, até uns 2 min — e a distância é medida de
 * onde o ônibus ESTAVA. Nesse meio-tempo ele andou: descontar esse trecho tira
 * o atraso sistemático justamente das previsões curtas, as que disparam o aviso.
 */
internal fun metrosDescontandoIdade(metros: Double, veiculo: Veiculo, velocidadeKmh: Double, agoraMs: Long): Double {
    if (veiculo.recebidoEmMs <= 0) return metros
    val idadeMs = idadeObservacaoMs(veiculo, agoraMs).coerceAtMost(IDADE_MAXIMA_DESCONTO_MS)
    return (metros - velocidadeKmh / 3.6 * idadeMs / 1_000.0).coerceAtLeast(0.0)
}

/** Posição mais velha que isso não se corrige andando com ela para a frente. */
internal const val IDADE_MAXIMA_DESCONTO_MS = 3 * 60_000L

/** [minutosPara] com o desconto da idade do GPS; sem [agoraMs], sem desconto. */
internal fun minutosAte(metros: Double, veiculo: Veiculo, velocidadeKmh: Double, agoraMs: Long?): Int =
    minutosPara(agoraMs?.let { metrosDescontandoIdade(metros, veiculo, velocidadeKmh, it) } ?: metros, velocidadeKmh)

/**
 * O que a folha mostra no cartão de chegada: os minutos e, se achou, o ponto.
 * [comMedia] diz se a velocidade veio do histórico recente — é o que decide a
 * largura da [faixa].
 */
internal data class EstimativaChegada(
    val minutos: Int?,
    val ponto: PontoDeEmbarque?,
    val comMedia: Boolean = false
) {
    val faixa: FaixaChegada? get() = minutos?.let { faixaDeChegada(it, comMedia) }
}

/**
 * "8–12 min"; quando [minimo] == [maximo] é o "≤1 min" do ônibus chegando.
 * Com mais de uma hora pela frente, a faixa exata não ajuda ninguém e não
 * cabe no cartão: vira "60+".
 */
internal data class FaixaChegada(val minimo: Int, val maximo: Int) {
    val texto: String get() = when {
        minimo >= 60 -> "60+"
        minimo == maximo -> "≤$maximo"
        else -> "$minimo–$maximo"
    }
}

/**
 * Um número só promete uma precisão que a previsão não tem. A faixa diz o
 * quanto confiar: mais estreita com a média real dos últimos minutos, mais
 * larga com a velocidade de um ping só. É assimétrica porque ônibus atrasa
 * mais do que adianta — sinal, ponto cheio, desvio.
 */
internal fun faixaDeChegada(minutos: Int, comMedia: Boolean): FaixaChegada {
    if (minutos <= 1) return FaixaChegada(1, 1)
    val (abaixo, acima) = if (comMedia) 0.15 to 0.30 else 0.25 to 0.50
    val minimo = (minutos * (1 - abaixo)).roundToInt().coerceAtLeast(1)
    val maximo = (minutos * (1 + acima)).roundToInt().coerceAtLeast(minimo + 1)
    return FaixaChegada(minimo, maximo)
}

/**
 * Previsão até o ponto de embarque quando a linha tem paradas no GTFS e há
 * um ponto a uma caminhada do usuário; senão, a previsão de sempre até ele
 * ([chegadaEstimadaMin]). Ônibus que já passou do ponto não ganha minutos.
 */
internal fun estimativaChegada(
    veiculo: Veiculo,
    usuarioLat: Double?,
    usuarioLon: Double?,
    segmentos: List<SegmentoTracado> = emptyList(),
    velocidadeMediaKmh: Double? = null,
    paradas: List<ParadaLinhaGtfs> = emptyList(),
    rumoGraus: Float? = veiculo.direcaoGraus,
    agoraMs: Long? = null
): EstimativaChegada? {
    if (usuarioLat == null || usuarioLon == null) return null
    return when (val ponto = pontoDeEmbarque(veiculo, PontoGeografico(usuarioLat, usuarioLon), paradas, rumoGraus)) {
        is PontoDeEmbarque.Adiante -> {
            val velocidade = velocidadeParaPrevisao(veiculo, velocidadeMediaKmh)
            EstimativaChegada(
                velocidade?.let { minutosAte(ponto.metrosAtePonto, veiculo, it, agoraMs) }, ponto,
                velocidadeMediaKmh != null
            )
        }
        is PontoDeEmbarque.JaPassou -> EstimativaChegada(null, ponto)
        null -> EstimativaChegada(
            chegadaEstimadaMin(veiculo, usuarioLat, usuarioLon, segmentos, velocidadeMediaKmh, agoraMs),
            null,
            velocidadeMediaKmh != null
        )
    }
}

private data class ProjecaoTracado(val distanciaAoInicioMetros: Double, val afastamentoMetros: Double)

private fun distanciaAdianteNoTracado(
    veiculo: Veiculo,
    usuario: PontoGeografico,
    segmentos: List<SegmentoTracado>
): Double? {
    if (segmentos.isEmpty()) return null
    val porRota = veiculo.rotaId?.let { rotaId ->
        segmentos.filter { it.origem.idInterno == rotaId }.takeIf { it.isNotEmpty() }
            ?: return null
    } ?: segmentos
    val sentido = normalizarSentido(veiculo.sentido)
    val candidatas = sentido?.let { esperado ->
        porRota.filter { normalizarSentido(it.sentido) == esperado }
            .takeIf { it.isNotEmpty() } ?: return null
    } ?: porRota
    return candidatas.mapNotNull { segmento ->
        val posicaoVeiculo = projetarNoTracado(
            PontoGeografico(veiculo.latitude, veiculo.longitude), segmento.pontos
        ) ?: return@mapNotNull null
        val posicaoUsuario = projetarNoTracado(usuario, segmento.pontos) ?: return@mapNotNull null
        if (posicaoVeiculo.afastamentoMetros > 250 || posicaoUsuario.afastamentoMetros > 500) {
            return@mapNotNull null
        }
        (posicaoUsuario.distanciaAoInicioMetros - posicaoVeiculo.distanciaAoInicioMetros)
            .takeIf { it > 0 }
    }.minOrNull()
}

private fun normalizarSentido(valor: String?): String? = when (valor?.trim()?.lowercase()) {
    "1", "v", "volta" -> "volta"
    "2", "i", "ida" -> "ida"
    else -> null
}

private fun projetarNoTracado(
    ponto: PontoGeografico,
    tracado: List<PontoGeografico>
): ProjecaoTracado? {
    if (tracado.size < 2) return null
    val metrosPorGrau = 111_320.0
    val cosLatitude = cos(ponto.latitude * Math.PI / 180.0)
    var acumulada = 0.0
    var melhor: ProjecaoTracado? = null
    for (indice in 0 until tracado.lastIndex) {
        val inicio = tracado[indice]
        val fim = tracado[indice + 1]
        val ax = (inicio.longitude - ponto.longitude) * metrosPorGrau * cosLatitude
        val ay = (inicio.latitude - ponto.latitude) * metrosPorGrau
        val bx = (fim.longitude - ponto.longitude) * metrosPorGrau * cosLatitude
        val by = (fim.latitude - ponto.latitude) * metrosPorGrau
        val dx = bx - ax
        val dy = by - ay
        val tamanhoQuadrado = dx * dx + dy * dy
        val t = if (tamanhoQuadrado == 0.0) 0.0 else (-(ax * dx + ay * dy) / tamanhoQuadrado).coerceIn(0.0, 1.0)
        val projetadoX = ax + t * dx
        val projetadoY = ay + t * dy
        val tamanho = sqrt(tamanhoQuadrado)
        val candidato = ProjecaoTracado(
            distanciaAoInicioMetros = acumulada + t * tamanho,
            afastamentoMetros = sqrt(projetadoX * projetadoX + projetadoY * projetadoY)
        )
        if (melhor == null || candidato.afastamentoMetros < melhor.afastamentoMetros) melhor = candidato
        acumulada += tamanho
    }
    return melhor
}

/**
 * Nome da linha, ou `null` quando o catálogo ainda não trouxe um.
 *
 * Devolve `null` em vez de montar "Linha 415T" aqui: assim a regra — usar o
 * nome só se ele existir e não for em branco — continua sendo função pura,
 * testável em JVM, e o texto do fallback vive em `strings.xml`.
 */
internal fun nomeDaLinha(veiculo: Veiculo): String? =
    veiculo.linhaNome?.takeIf { it.isNotBlank() }

/** "24 MB" / "1,2 GB" — tamanho aproximado de download para avisos de consumo de dados. */
internal fun formatarBytes(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb < 1024) {
        "%.0f MB".format(Locale.getDefault(), mb)
    } else {
        "%.1f GB".format(Locale.getDefault(), mb / 1024.0)
    }
}
