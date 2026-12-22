package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.util.GeoUtils

/**
 * Velocidade média real de cada veículo nos últimos minutos, a partir das
 * posições que o próprio polling já traz.
 *
 * A previsão de chegada usava a velocidade instantânea do último ping: um
 * ônibus parado no sinal sumia da estimativa, e um que passou a 50 km/h numa
 * reta prometia chegar cedo demais. A média do trecho recente já embute
 * sinais, pontos e trânsito.
 */
internal class HistoricoPosicoes(
    private val janelaMs: Long = JANELA_HISTORICO_MS,
    private val maxAmostras: Int = MAX_AMOSTRAS
) {
    private val porChave = HashMap<String, ArrayDeque<AmostraPosicao>>()

    /**
     * Rumo de cada veículo tirado das próprias posições, atualizado a cada
     * [registrar]. A SPPO nem sempre manda o rumo do GPS, e sem rumo não dá
     * para saber se o ônibus vem ou vai.
     */
    var rumos: Map<String, Float> = emptyMap()
        private set

    /**
     * Guarda a posição atual de cada veículo e devolve as médias que já dá
     * para calcular. Registrar o mesmo ping duas vezes não muda nada — por
     * isso é seguro chamar de dentro de `_state.update`, que pode repetir.
     */
    fun registrar(veiculos: Collection<Veiculo>): Map<String, Double> {
        val presentes = HashSet<String>(veiculos.size)
        val medias = HashMap<String, Double>()
        val rumosAtuais = HashMap<String, Float>()
        for (veiculo in veiculos) {
            val chave = veiculo.chave
            presentes += chave
            val instante = veiculo.timestampMs.takeIf { it > 0 } ?: veiculo.recebidoEmMs
            val amostras = porChave.getOrPut(chave) { ArrayDeque() }
            if (amostras.isEmpty() || instante > amostras.last().instanteMs) {
                amostras.addLast(AmostraPosicao(instante, veiculo.latitude, veiculo.longitude))
            }
            while (amostras.size > maxAmostras ||
                (amostras.isNotEmpty() && amostras.first().instanteMs < instante - janelaMs)
            ) {
                amostras.removeFirst()
            }
            velocidadeMediaKmh(amostras)?.let { medias[chave] = it }
            rumoRecente(amostras)?.let { rumosAtuais[chave] = it }
        }
        porChave.keys.retainAll(presentes)
        rumos = rumosAtuais
        return medias
    }

    companion object {
        const val JANELA_HISTORICO_MS = 10 * 60_000L
        const val MAX_AMOSTRAS = 40
    }
}

internal data class AmostraPosicao(val instanteMs: Long, val latitude: Double, val longitude: Double)

/** Só a parte mais recente do histórico entra na média: o trânsito muda rápido. */
internal const val JANELA_MEDIA_MS = 6 * 60_000L

/** Abaixo disso a média é um ou dois pings e vale tão pouco quanto a instantânea. */
internal const val JANELA_MINIMA_MS = 90_000L

/**
 * O GPS de um ônibus parado "anda" 10–20 m de um ping para o outro. Somar
 * esses saltos inventaria velocidade; só conta o trajeto quando ele se afasta
 * do último ponto contado por pelo menos esta distância.
 */
private const val PASSO_MINIMO_M = 30.0

private const val VELOCIDADE_MAXIMA_KMH = 90.0

/**
 * Distância percorrida sobre o tempo decorrido, somando o caminho em passos
 * — não a linha reta do primeiro ao último ponto, que encurta as curvas.
 */
internal fun velocidadeMediaKmh(amostras: List<AmostraPosicao>): Double? {
    if (amostras.size < 2) return null
    val ultima = amostras.last()
    val recentes = amostras.filter { it.instanteMs >= ultima.instanteMs - JANELA_MEDIA_MS }
    val primeira = recentes.first()
    val decorridoMs = ultima.instanteMs - primeira.instanteMs
    if (decorridoMs < JANELA_MINIMA_MS) return null

    var percorrido = 0.0
    var ancora = primeira
    for (amostra in recentes.drop(1)) {
        val passo = GeoUtils.distanciaMetros(ancora.latitude, ancora.longitude, amostra.latitude, amostra.longitude)
        if (passo >= PASSO_MINIMO_M) {
            percorrido += passo
            ancora = amostra
        }
    }
    val kmh = percorrido / (decorridoMs / 1_000.0) * 3.6
    return kmh.coerceAtMost(VELOCIDADE_MAXIMA_KMH)
}

/** O rumo só vale se o ônibus andou isto — abaixo é o GPS "tremendo" parado. */
private const val DESLOCAMENTO_MINIMO_RUMO_M = 40.0

/** Rumo de minutos atrás já não diz para onde o ônibus vai agora. */
private const val JANELA_RUMO_MS = 3 * 60_000L

/**
 * Direção do último deslocamento de verdade: da posição recente mais nova
 * que esteja a [DESLOCAMENTO_MINIMO_RUMO_M] da atual, até a atual.
 */
internal fun rumoRecente(amostras: List<AmostraPosicao>): Float? {
    val ultima = amostras.lastOrNull() ?: return null
    for (indice in amostras.lastIndex - 1 downTo 0) {
        val anterior = amostras[indice]
        if (anterior.instanteMs < ultima.instanteMs - JANELA_RUMO_MS) return null
        val deslocamento = GeoUtils.distanciaMetros(
            anterior.latitude, anterior.longitude, ultima.latitude, ultima.longitude
        )
        if (deslocamento >= DESLOCAMENTO_MINIMO_RUMO_M) {
            return GeoUtils.rumoGraus(anterior.latitude, anterior.longitude, ultima.latitude, ultima.longitude)
        }
    }
    return null
}
