package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.PontoGeografico
import br.com.riobusrj.data.model.SegmentoTracado
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.util.GeoUtils
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Ônibus andando sobre o traçado entre uma posição e outra.
 *
 * Sem isso o marcador desliza em linha reta até o ping novo (cortando a
 * esquina) e fica parado até o próximo — na SPPO, cerca de 1 min. Aqui ele
 * segue pelo traçado na velocidade média recente ([HistoricoPosicoes]),
 * partindo do instante em que a posição chegou.
 *
 * O ponto de partida é a posição recebida adiantada por 3/4 da idade do GPS
 * (até [PROJECAO_IDADE_COMPENSADA_MAXIMA_MS]): o ônibus andou enquanto o dado
 * vinha da Prefeitura. Até a 2.1.9 o marcador partia do ping como chegou e
 * ficava com o mesmo atraso do dado — em 22/10/2026, ~37 s na mediana, ou
 * ~85 m atrás do ônibus. Cada ping novo é adiantado do mesmo jeito, então cai perto
 * de onde o marcador já está e não o puxa para trás.
 */

/** Por quanto tempo depois da posição nova o ônibus segue andando. Cobre a cadência da SPPO e do DETRO (~60 s). */
internal const val PROJECAO_JANELA_MS = 75_000L

/**
 * Teto da idade do GPS que o marcador desconta. Além disso o ônibus pode ter
 * parado, virado ou chegado ao ponto final: melhor ficar atrás do que inventar.
 */
internal const val PROJECAO_IDADE_COMPENSADA_MAXIMA_MS = 60_000L

/**
 * Parte da idade que vira avanço. Com a idade inteira o marcador passava ~20 m
 * à frente do ônibus (a média recente não vê a parada que vem); com 3/4 fica
 * centrado. Medido em 22/10/2026 com 20 min de SPPO, 254 ônibus de 11 linhas,
 * igual nas duas metades da coleta.
 */
internal const val PROJECAO_FRACAO_IDADE = 0.75

/** Teto do avanço sobre o traçado (idade descontada mais a janela), mesmo com média alta. */
internal const val PROJECAO_AVANCO_MAXIMO_M = 450.0

/**
 * Sem posição nova depois disso, o ônibus provavelmente parou (ponto final,
 * engarrafamento): o marcador volta para onde o GPS diz que ele está.
 */
internal const val PROJECAO_RETORNO_MS = 150_000L

/** Abaixo disso a média é de ônibus parado ou quase: não anda. */
private const val VELOCIDADE_MINIMA_KMH = 5.0

/** Velocidade do ping atual abaixo disso em SPPO/BRT indica carro parado (semáforo/trânsito): não projeta. */
private const val VELOCIDADE_PARADO_GPS_KMH = 3.0

/** Nos primeiros 90 s (antes da média existir), usa 75% da velocidade instantânea do GPS, limitada a 35 km/h. */
private const val FATOR_VELOCIDADE_INSTANTANEA = 0.75
private const val VELOCIDADE_INSTANTANEA_MAXIMA_KMH = 35.0

/** Posição mais velha que isso (cache da abertura, sinal atrasado) não anda. */
private const val IDADE_MAXIMA_PROJECAO_MS = 3 * 60_000L

/** O shape do GTFS segue a rua; mais longe que isso o ônibus não está nele. */
private const val AFASTAMENTO_MAXIMO_GTFS_M = 50.0

/** Traçados DETRO reconstruídos são aproximados. */
private const val AFASTAMENTO_MAXIMO_DETRO_M = 120.0

/** Rumo do ônibus contra o trecho: até isto é o mesmo sentido; a partir de 180 − isto, o contrário. */
private const val TOLERANCIA_RUMO_GRAUS = 50.0

/** Ping novo um pouco atrás do que já foi desenhado: o ônibus espera em vez de voltar. */
internal const val PROJECAO_RECUO_TOLERADO_M = 150.0

private const val METROS_POR_GRAU = 111_320.0

/**
 * Um traçado pronto para medir e andar: distâncias acumuladas calculadas uma
 * vez, numa escala fixa (latitude do primeiro ponto) para ida e volta baterem.
 */
internal class Trilho(
    pontos: List<PontoGeografico>,
    val afastamentoMaximoM: Double,
    /** `direction_id` do GTFS (0 ida, 1 volta) quando o shape é de um sentido só; null no shape geral e no DETRO. */
    val direcao: Int? = null
) {
    private val latitudes = DoubleArray(pontos.size) { pontos[it].latitude }
    private val longitudes = DoubleArray(pontos.size) { pontos[it].longitude }
    private val cosLatitude = cos((pontos.firstOrNull()?.latitude ?: 0.0) * Math.PI / 180.0)
    private val acumulado = DoubleArray(pontos.size)

    init {
        for (i in 1 until pontos.size) {
            val dx = (longitudes[i] - longitudes[i - 1]) * METROS_POR_GRAU * cosLatitude
            val dy = (latitudes[i] - latitudes[i - 1]) * METROS_POR_GRAU
            acumulado[i] = acumulado[i - 1] + sqrt(dx * dx + dy * dy)
        }
    }

    val comprimentoM: Double get() = if (acumulado.isEmpty()) 0.0 else acumulado.last()

    internal data class Localizacao(val distanciaM: Double, val afastamentoM: Double, val rumoTrechoGraus: Float)

    /** O ponto do traçado mais perto de [latitude]/[longitude]. */
    fun localizar(latitude: Double, longitude: Double): Localizacao? {
        if (latitudes.size < 2) return null
        var melhor: Localizacao? = null
        var melhorIndice = 0
        for (i in 0 until latitudes.lastIndex) {
            val ax = (longitudes[i] - longitude) * METROS_POR_GRAU * cosLatitude
            val ay = (latitudes[i] - latitude) * METROS_POR_GRAU
            val dx = (longitudes[i + 1] - longitudes[i]) * METROS_POR_GRAU * cosLatitude
            val dy = (latitudes[i + 1] - latitudes[i]) * METROS_POR_GRAU
            val tamanho2 = dx * dx + dy * dy
            val t = if (tamanho2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / tamanho2).coerceIn(0.0, 1.0)
            val px = ax + t * dx
            val py = ay + t * dy
            val afastamento = sqrt(px * px + py * py)
            if (melhor == null || afastamento < melhor.afastamentoM) {
                melhor = Localizacao(acumulado[i] + t * sqrt(tamanho2), afastamento, 0f)
                melhorIndice = i
            }
        }
        return melhor?.copy(rumoTrechoGraus = rumoDoTrecho(melhorIndice))
    }

    /** O ponto a [distanciaM] do início, pelo traçado (presa às pontas). */
    fun pontoEm(distanciaM: Double): PontoGeografico {
        val d = distanciaM.coerceIn(0.0, comprimentoM)
        val baixo = indiceDoTrecho(d)
        val alto = baixo + 1
        val trecho = acumulado[alto] - acumulado[baixo]
        val f = if (trecho <= 0.0) 0.0 else (d - acumulado[baixo]) / trecho
        return PontoGeografico(
            latitudes[baixo] + (latitudes[alto] - latitudes[baixo]) * f,
            longitudes[baixo] + (longitudes[alto] - longitudes[baixo]) * f
        )
    }

    /** Rumo do trecho em que fica [distanciaM], no sentido do traçado. */
    fun rumoEm(distanciaM: Double): Float = rumoDoTrecho(indiceDoTrecho(distanciaM.coerceIn(0.0, comprimentoM)))

    /** Início do trecho que contém [d] (busca binária nas distâncias acumuladas). */
    private fun indiceDoTrecho(d: Double): Int {
        var baixo = 0
        var alto = acumulado.lastIndex
        while (alto - baixo > 1) {
            val meio = (baixo + alto) ushr 1
            if (acumulado[meio] <= d) baixo = meio else alto = meio
        }
        return baixo
    }

    private fun rumoDoTrecho(i: Int): Float =
        GeoUtils.rumoGraus(latitudes[i], longitudes[i], latitudes[i + 1], longitudes[i + 1])
}

/**
 * Por onde o ônibus anda desde a posição recebida em [instanteMs].
 * [sentido] é +1 no sentido do traçado e −1 contra ele. O −1 só vale no shape
 * geral da linha (um sentido só, que a volta percorre ao contrário quando usa as
 * mesmas ruas); no shape do sentido do ônibus é sempre +1. [idadeCompensadaMs]
 * é quanto o GPS já tinha de idade ao chegar: o ônibus parte adiantado disso.
 * [avancoMinimoM] segura o ônibus onde ele já estava desenhado quando o ping
 * novo veio atrás.
 */
internal data class Ancora(
    val trilho: Trilho,
    val distanciaM: Double,
    val sentido: Int,
    val instanteMs: Long,
    val metrosPorSegundo: Double,
    val idadeCompensadaMs: Long = 0L,
    val avancoMinimoM: Double = 0.0
) {
    fun avancoEm(agoraMs: Long): Double {
        val segundos = ((agoraMs - instanteMs).coerceIn(0L, PROJECAO_JANELA_MS) + idadeCompensadaMs) / 1_000.0
        return maxOf(avancoMinimoM, minOf(metrosPorSegundo * segundos, PROJECAO_AVANCO_MAXIMO_M))
    }

    fun distanciaEm(agoraMs: Long): Double =
        (distanciaM + sentido * avancoEm(agoraMs)).coerceIn(0.0, trilho.comprimentoM)

    fun posicaoEm(agoraMs: Long): PontoGeografico = trilho.pontoEm(distanciaEm(agoraMs))

    /** Para onde a seta aponta enquanto anda: o trecho do traçado, virado na volta. */
    fun rumoEm(agoraMs: Long): Float {
        val rumo = trilho.rumoEm(distanciaEm(agoraMs))
        return if (sentido > 0) rumo else (rumo + 180f) % 360f
    }

    /** Passou da janela: não anda mais até o próximo ping. */
    fun parado(agoraMs: Long): Boolean = agoraMs - instanteMs >= PROJECAO_JANELA_MS
}

/**
 * Traçados de cada linha selecionada, pela chave dela: o shape geral do GTFS, o
 * de cada sentido ([tracadosSentido], `direction_id` → pontos) e os do DETRO.
 */
internal fun trilhosPorLinha(
    tracados: Map<String, List<Pair<Double, Double>>>,
    tracadosDetro: Map<String, List<SegmentoTracado>>,
    tracadosSentido: Map<String, Map<Int, List<Pair<Double, Double>>>> = emptyMap()
): Map<String, List<Trilho>> {
    val saida = HashMap<String, List<Trilho>>()
    tracados.forEach { (linhaId, pontos) ->
        if (pontos.size >= 2) {
            saida[linhaId] = listOf(Trilho(pontos.map { (la, lo) -> PontoGeografico(la, lo) }, AFASTAMENTO_MAXIMO_GTFS_M))
        }
    }
    tracadosSentido.forEach { (linhaId, porSentido) ->
        val trilhos = porSentido.filterValues { it.size >= 2 }.map { (direcao, pontos) ->
            Trilho(pontos.map { (la, lo) -> PontoGeografico(la, lo) }, AFASTAMENTO_MAXIMO_GTFS_M, direcao)
        }
        if (trilhos.isNotEmpty()) saida[linhaId] = saida[linhaId].orEmpty() + trilhos
    }
    tracadosDetro.forEach { (linhaId, segmentos) ->
        val trilhos = segmentos.filter { it.pontos.size >= 2 }.map { Trilho(it.pontos, AFASTAMENTO_MAXIMO_DETRO_M) }
        if (trilhos.isNotEmpty()) saida[linhaId] = saida[linhaId].orEmpty() + trilhos
    }
    return saida
}

/**
 * Onde e como o ônibus começa a andar, ou null quando não deve: sem traçado
 * por perto, sem rumo que diga o sentido, parado, com sinal atrasado ou velho.
 * Na dúvida o marcador fica no GPS, como antes.
 *
 * [rumoGraus]: o tirado das últimas posições quando há, que é o movimento de
 * verdade; senão o do GPS.
 */
internal fun ancorar(
    veiculo: Veiculo,
    trilhos: List<Trilho>,
    velocidadeMediaKmh: Double?,
    rumoGraus: Float?,
    agoraMs: Long
): Ancora? {
    if (trilhos.isEmpty() || rumoGraus == null) return null
    val idade = idadeObservacaoMs(veiculo, agoraMs)
    if (veiculo.sinalAtrasado || idade > IDADE_MAXIMA_PROJECAO_MS) return null
    // Ping atual indicando carro parado em SPPO/BRT freia a projeção imediatamente.
    val velGps = veiculo.velocidadeKmh
    if (veiculo.fonte != Fonte.DETRO && velGps != null && velGps < VELOCIDADE_PARADO_GPS_KMH) return null
    val kmh = velocidadeMediaKmh?.takeIf { it >= VELOCIDADE_MINIMA_KMH }
        ?: velGps?.takeIf { it >= VELOCIDADE_MINIMA_KMH }
            ?.let { (it * FATOR_VELOCIDADE_INSTANTANEA).coerceAtMost(VELOCIDADE_INSTANTANEA_MAXIMA_KMH) }
        ?: return null
    // No DETRO a idade é só desde o recebimento (o relógio da origem não serve), então quase não desconta.
    val compensada = (idade.coerceIn(0L, PROJECAO_IDADE_COMPENSADA_MAXIMA_MS) * PROJECAO_FRACAO_IDADE).toLong()

    // Primeiro o shape do sentido do ônibus; fora dele (desvio, sentido errado na
    // origem), o shape geral e o DETRO, como até a 2.1.11.
    val direcao = direcaoDoSentido(veiculo.sentido)
    val doSentido = if (direcao == null) emptyList() else trilhos.filter { it.direcao == direcao }
    return melhorAncora(veiculo, doSentido, rumoGraus, kmh, compensada, agoraMs)
        ?: melhorAncora(veiculo, trilhos.filter { it.direcao == null }, rumoGraus, kmh, compensada, agoraMs)
}

/**
 * `direction_id` do GTFS pelo sentido que a fonte manda: o Worker escreve `I`, `V`
 * ou `C` (ônibus) e `ida`/`volta` (BRT). Circular é um shape só, o 0. Números
 * ficam de fora: SPPO e telas antigas não concordam sobre o que 1 e 2 querem dizer.
 */
internal fun direcaoDoSentido(sentido: String?): Int? = when (sentido?.trim()?.lowercase()) {
    "i", "ida", "c", "circular" -> 0
    "v", "volta" -> 1
    else -> null
}

private fun melhorAncora(
    veiculo: Veiculo,
    trilhos: List<Trilho>,
    rumoGraus: Float,
    kmh: Double,
    compensada: Long,
    agoraMs: Long
): Ancora? {
    var melhor: Ancora? = null
    var melhorAfastamento = Double.MAX_VALUE
    for (trilho in trilhos) {
        val local = trilho.localizar(veiculo.latitude, veiculo.longitude) ?: continue
        if (local.afastamentoM > trilho.afastamentoMaximoM || local.afastamentoM >= melhorAfastamento) continue
        val diferenca = GeoUtils.diferencaDeRumo(rumoGraus, local.rumoTrechoGraus).toDouble()
        val sentido = when {
            diferenca <= TOLERANCIA_RUMO_GRAUS -> 1
            // No shape do próprio sentido, andar ao contrário é dado errado.
            diferenca >= 180.0 - TOLERANCIA_RUMO_GRAUS && trilho.direcao == null -> -1
            else -> continue
        }
        melhor = Ancora(trilho, local.distanciaM, sentido, agoraMs, kmh / 3.6, compensada)
        melhorAfastamento = local.afastamentoM
    }
    return melhor
}

/**
 * O ping novo caiu um pouco atrás de onde o ônibus já estava desenhado (ele
 * andou menos que a média): em vez de voltar, ele espera ali até a conta
 * alcançá-lo. Atrás demais, ou em outro traçado ou sentido, vale o ping.
 */
internal fun semRecuo(anterior: Ancora?, nova: Ancora, agoraMs: Long): Ancora {
    if (anterior == null || anterior.trilho !== nova.trilho || anterior.sentido != nova.sentido) return nova
    val exibida = anterior.distanciaEm(agoraMs)
    // A nova já parte adiantada pela idade do GPS; compara com onde ela começa.
    val avancoInicial = nova.avancoEm(agoraMs)
    val atras = nova.sentido * (exibida - nova.distanciaM) - avancoInicial
    return if (atras > 0.0 && atras <= PROJECAO_RECUO_TOLERADO_M) {
        nova.copy(avancoMinimoM = avancoInicial + atras)
    } else {
        nova
    }
}

/**
 * [alvo] escrito perto de [atual] (diferença de −180 a 180), para a animação
 * girar pelo lado curto: de 350° para 10° são 20°, não 340° ao contrário.
 */
internal fun rumoMaisPerto(atual: Float, alvo: Float): Float {
    val diferenca = ((alvo - atual) % 360f + 540f) % 360f - 180f
    return atual + diferenca
}
