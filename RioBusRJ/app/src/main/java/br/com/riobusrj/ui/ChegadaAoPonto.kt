package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import br.com.riobusrj.data.model.PontoGeografico
import br.com.riobusrj.data.model.SegmentoTracado
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.util.GeoUtils
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Para onde a previsão aponta: o ponto de ônibus onde o usuário embarcaria,
 * não a posição dele. Quem está a 300 m do ponto quer saber quando o ônibus
 * chega LÁ.
 *
 * As paradas do GTFS em ordem de `stop_sequence` já desenham o percurso de
 * cada sentido; é sobre essa poligonal que medimos quanto falta — mais fiel
 * que a linha reta e disponível para toda linha SPPO/BRT, com ou sem shape.
 */
internal sealed interface PontoDeEmbarque {
    val parada: ParadaLinhaGtfs
    /** Caminhada em linha reta do usuário até o ponto. */
    val metrosUsuarioAoPonto: Double

    /** O ônibus ainda vai passar: faltam [metrosAtePonto] pelo percurso. */
    data class Adiante(
        override val parada: ParadaLinhaGtfs,
        override val metrosUsuarioAoPonto: Double,
        val metrosAtePonto: Double
    ) : PontoDeEmbarque

    /**
     * O ônibus já passou do ponto do usuário neste sentido. Só é afirmado
     * quando o rumo do GPS confirma o sentido — sem rumo, não dá para saber
     * se ele vai ou volta, e aí preferimos não dizer nada.
     */
    data class JaPassou(
        override val parada: ParadaLinhaGtfs,
        override val metrosUsuarioAoPonto: Double,
        /** Quanto o ônibus já andou depois do ponto, pelo percurso. */
        val metrosAposPonto: Double = 0.0
    ) : PontoDeEmbarque
}

/** Chave das paradas carregadas para a previsão: fonte + código da linha. */
internal fun chaveParadasDaLinha(veiculo: Veiculo): String = chaveParadas(veiculo.fonte, veiculo.linhaCodigo)

internal fun chaveParadas(fonte: Fonte, codigo: String): String = "${fonte.name}:${codigo.uppercase()}"

/** Mais longe que isso o usuário não vai a pé até o ponto; a previsão volta a ser até ele. */
internal const val CAMINHADA_MAXIMA_M = 800.0

/**
 * A poligonal das paradas corta as curvas entre um ponto e outro, então o
 * ônibus pode estar um pouco fora dela mesmo andando na linha certa.
 */
private const val AFASTAMENTO_MAXIMO_VEICULO_M = 350.0

/** Rumo do GPS contra o sentido do percurso: acima disso é o outro sentido. */
private const val DIFERENCA_RUMO_MAXIMA_GRAUS = 70.0

/**
 * [rumoGraus] é o do GPS quando vem, ou o tirado das últimas posições
 * ([HistoricoPosicoes.rumos]) — quem chama escolhe.
 */
internal fun pontoDeEmbarque(
    veiculo: Veiculo,
    usuario: PontoGeografico,
    paradas: List<ParadaLinhaGtfs>,
    rumoGraus: Float? = veiculo.direcaoGraus
): PontoDeEmbarque? = melhorCandidato(veiculo, paradas, rumoGraus) { percurso ->
    percurso.paradaMaisProxima(usuario)?.takeIf { it.second <= CAMINHADA_MAXIMA_M }
}

/**
 * Como [pontoDeEmbarque], mas para um ponto já escolhido — o do aviso de
 * chegada marcado no Guia. Só os percursos que passam por ele contam.
 */
internal fun aproximacaoDaParada(
    veiculo: Veiculo,
    stopId: String,
    paradas: List<ParadaLinhaGtfs>,
    rumoGraus: Float? = veiculo.direcaoGraus
): PontoDeEmbarque? = melhorCandidato(veiculo, paradas, rumoGraus) { percurso ->
    percurso.paradas.indexOfFirst { it.stopId == stopId }.takeIf { it >= 0 }?.let { it to 0.0 }
}

private fun melhorCandidato(
    veiculo: Veiculo,
    paradas: List<ParadaLinhaGtfs>,
    rumoGraus: Float?,
    escolherParada: (Percurso) -> Pair<Int, Double>?
): PontoDeEmbarque? {
    if (paradas.isEmpty()) return null
    val posicaoVeiculo = PontoGeografico(veiculo.latitude, veiculo.longitude)
    val candidatos = percursosDe(paradas).mapNotNull { percurso ->
        avaliarPercurso(percurso, posicaoVeiculo, rumoGraus, escolherParada)
    }
    // O rumo normalmente elimina um dos sentidos. Se os dois sobrarem (sem
    // rumo, ou linha circular), vale o que o ônibus alcança primeiro.
    return candidatos.filterIsInstance<PontoDeEmbarque.Adiante>().minByOrNull { it.metrosAtePonto }
        ?: candidatos.firstOrNull()
}

/**
 * Um percurso por sentido e destino, na ordem das paradas. Variantes de
 * viagem do mesmo sentido repetem as paradas; fica a primeira ocorrência.
 *
 * Cada sentido já vem montado, com os pontos prontos para projetar. A lista de
 * paradas de uma linha é a mesma entre uma rodada e outra (ver
 * `MainViewModel.carregarParadas`), mas a previsão é pedida para cada ônibus
 * dela: agrupar, ordenar e converter as paradas a cada veículo dominava o
 * custo do cartão "Próximo no seu ponto".
 */
internal class Percurso(val paradas: List<ParadaLinhaGtfs>) {
    val pontos: List<PontoGeografico> = paradas.map { PontoGeografico(it.latitude, it.longitude) }

    /** Última consulta: o usuário é o mesmo para todos os ônibus de uma rodada. */
    @Volatile private var ultimaConsulta: Pair<PontoGeografico, Pair<Int, Double>?>? = null

    /** Índice da parada mais perto de [usuario] e a distância em linha reta até ela. */
    fun paradaMaisProxima(usuario: PontoGeografico): Pair<Int, Double>? {
        ultimaConsulta?.let { (ponto, resultado) -> if (ponto == usuario) return resultado }
        var melhor: Pair<Int, Double>? = null
        for (i in pontos.indices) {
            val d = GeoUtils.distanciaMetros(usuario.latitude, usuario.longitude, pontos[i].latitude, pontos[i].longitude)
            if (melhor == null || d < melhor.second) melhor = i to d
        }
        ultimaConsulta = usuario to melhor
        return melhor
    }
}

private const val MAX_LINHAS_EM_CACHE = 24
private val cachePercursos = ArrayDeque<Pair<List<ParadaLinhaGtfs>, List<Percurso>>>()

/** Guardado pela identidade da lista: só uma carga nova das paradas refaz os percursos. */
private fun percursosDe(paradas: List<ParadaLinhaGtfs>): List<Percurso> = synchronized(cachePercursos) {
    cachePercursos.firstOrNull { it.first === paradas }?.let { return it.second }
    val percursos = paradas.groupBy { it.direcaoId to it.destino }
        .values
        .map { grupo -> grupo.sortedBy { it.sequencia }.distinctBy { it.stopId } }
        .filter { it.size >= 2 }
        .map(::Percurso)
    cachePercursos.addFirst(paradas to percursos)
    while (cachePercursos.size > MAX_LINHAS_EM_CACHE) cachePercursos.removeLast()
    percursos
}

private fun avaliarPercurso(
    percurso: Percurso,
    posicaoVeiculo: PontoGeografico,
    rumoVeiculo: Float?,
    escolherParada: (Percurso) -> Pair<Int, Double>?
): PontoDeEmbarque? {
    val pontos = percurso.pontos
    val projecao = projetarNaPoligonal(posicaoVeiculo, pontos) ?: return null
    if (projecao.afastamentoMetros > AFASTAMENTO_MAXIMO_VEICULO_M) return null
    if (rumoVeiculo != null && diferencaAngular(rumoVeiculo.toDouble(), projecao.rumoTrechoGraus) >
        DIFERENCA_RUMO_MAXIMA_GRAUS
    ) {
        return null
    }

    val (indice, caminhada) = escolherParada(percurso) ?: return null

    val parada = percurso.paradas[indice]
    val faltam = acumuladoAteVertice(pontos, indice, posicaoVeiculo.latitude) - projecao.distanciaAoInicioMetros
    return when {
        faltam > 0 -> PontoDeEmbarque.Adiante(parada, caminhada, faltam)
        rumoVeiculo != null -> PontoDeEmbarque.JaPassou(parada, caminhada, -faltam)
        else -> null
    }
}

/**
 * As paradas que o ônibus ainda vai alcançar no sentido em que anda, com os
 * metros até cada uma pelo percurso. Exige rumo: sem ele não dá para escolher
 * o sentido. A última parada de cada sentido fica de fora — é o ponto final,
 * onde o ônibus para e não "passa".
 */
internal fun paradasAdiante(
    veiculo: Veiculo,
    paradas: List<ParadaLinhaGtfs>,
    rumoGraus: Float
): List<Pair<ParadaLinhaGtfs, Double>> {
    val posicao = PontoGeografico(veiculo.latitude, veiculo.longitude)
    val (percurso, projecao) = percursosDe(paradas).mapNotNull { percurso ->
        val projecao = projetarNaPoligonal(posicao, percurso.pontos) ?: return@mapNotNull null
        if (projecao.afastamentoMetros > AFASTAMENTO_MAXIMO_VEICULO_M) return@mapNotNull null
        if (diferencaAngular(rumoGraus.toDouble(), projecao.rumoTrechoGraus) > DIFERENCA_RUMO_MAXIMA_GRAUS) {
            return@mapNotNull null
        }
        percurso to projecao
    }.minByOrNull { it.second.afastamentoMetros } ?: return emptyList()

    val paradasDoSentido = percurso.paradas
    val pontos = percurso.pontos
    val resultado = ArrayList<Pair<ParadaLinhaGtfs, Double>>()
    var acumulado = 0.0
    val metrosPorGrau = 111_320.0
    val cosLatitude = cos(posicao.latitude * Math.PI / 180.0)
    for (indice in 0 until paradasDoSentido.lastIndex) {
        if (indice > 0) {
            val a = pontos[indice - 1]
            val b = pontos[indice]
            val dx = (b.longitude - a.longitude) * metrosPorGrau * cosLatitude
            val dy = (b.latitude - a.latitude) * metrosPorGrau
            acumulado += sqrt(dx * dx + dy * dy)
        }
        val faltam = acumulado - projecao.distanciaAoInicioMetros
        if (faltam > 0) resultado += paradasDoSentido[indice] to faltam
    }
    return resultado
}

private data class ProjecaoPoligonal(
    val distanciaAoInicioMetros: Double,
    val afastamentoMetros: Double,
    val rumoTrechoGraus: Double
)

/**
 * [latitudeReferencia] fixa a escala da longitude: duas projeções sobre o
 * mesmo traçado (ônibus e alvo) só são comparáveis se usarem a mesma.
 */
private fun projetarNaPoligonal(
    ponto: PontoGeografico,
    pontos: List<PontoGeografico>,
    latitudeReferencia: Double = ponto.latitude
): ProjecaoPoligonal? {
    if (pontos.size < 2) return null
    val metrosPorGrau = 111_320.0
    val cosLatitude = cos(latitudeReferencia * Math.PI / 180.0)
    var acumulada = 0.0
    var melhor: ProjecaoPoligonal? = null
    for (indice in 0 until pontos.lastIndex) {
        val inicio = pontos[indice]
        val fim = pontos[indice + 1]
        val ax = (inicio.longitude - ponto.longitude) * metrosPorGrau * cosLatitude
        val ay = (inicio.latitude - ponto.latitude) * metrosPorGrau
        val dx = (fim.longitude - inicio.longitude) * metrosPorGrau * cosLatitude
        val dy = (fim.latitude - inicio.latitude) * metrosPorGrau
        val tamanhoQuadrado = dx * dx + dy * dy
        val t = if (tamanhoQuadrado == 0.0) 0.0 else (-(ax * dx + ay * dy) / tamanhoQuadrado).coerceIn(0.0, 1.0)
        val px = ax + t * dx
        val py = ay + t * dy
        val tamanho = sqrt(tamanhoQuadrado)
        val afastamento = sqrt(px * px + py * py)
        if (melhor == null || afastamento < melhor.afastamentoMetros) {
            melhor = ProjecaoPoligonal(
                distanciaAoInicioMetros = acumulada + t * tamanho,
                afastamentoMetros = afastamento,
                rumoTrechoGraus = GeoUtils.rumoGraus(inicio.latitude, inicio.longitude, fim.latitude, fim.longitude)
                    .toDouble()
            )
        }
        acumulada += tamanho
    }
    return melhor
}

/** Mesma escala de [projetarNaPoligonal] (cosseno da latitude do veículo), para as duas medidas baterem. */
private fun acumuladoAteVertice(pontos: List<PontoGeografico>, indice: Int, latitudeReferencia: Double): Double {
    val metrosPorGrau = 111_320.0
    val cosLatitude = cos(latitudeReferencia * Math.PI / 180.0)
    var total = 0.0
    for (i in 0 until indice) {
        val a = pontos[i]
        val b = pontos[i + 1]
        val dx = (b.longitude - a.longitude) * metrosPorGrau * cosLatitude
        val dy = (b.latitude - a.latitude) * metrosPorGrau
        total += sqrt(dx * dx + dy * dy)
    }
    return total
}

private fun diferencaAngular(a: Double, b: Double): Double {
    val d = abs(((a - b) % 360.0 + 360.0) % 360.0)
    return if (d > 180.0) 360.0 - d else d
}

// ---- DETRO: sem paradas, o "ponto" é um lugar sobre o traçado ----

/**
 * Traçados reconstruídos do DETRO são aproximados e o GPS vem a cada 60 s:
 * o ônibus pode aparecer mais longe da linha do que numa SPPO.
 */
private const val AFASTAMENTO_MAXIMO_VEICULO_DETRO_M = 400.0

/** Lugar marcado a mais que isso do traçado não está no percurso da linha. */
internal const val AFASTAMENTO_MAXIMO_ALVO_DETRO_M = 400.0

/**
 * Como [pontoDeEmbarque], mas para o DETRO: o percurso é o traçado de cada
 * sentido e o alvo é um lugar (o marcado pelo usuário, ou ele mesmo). Exige
 * rumo para afirmar que o ônibus já passou; sem rumo, só afirma "adiante".
 *
 * [nomeAlvo] e [metrosUsuarioAoAlvo] só vão para a tela.
 */
internal fun aproximacaoPeloTracado(
    veiculo: Veiculo,
    alvo: PontoGeografico,
    segmentos: List<SegmentoTracado>,
    rumoGraus: Float?,
    nomeAlvo: String,
    metrosUsuarioAoAlvo: Double = 0.0,
    afastamentoMaximoAlvo: Double = AFASTAMENTO_MAXIMO_ALVO_DETRO_M
): PontoDeEmbarque? {
    val posicao = PontoGeografico(veiculo.latitude, veiculo.longitude)
    val parada = ParadaLinhaGtfs(
        stopId = "alvo", nome = nomeAlvo, latitude = alvo.latitude, longitude = alvo.longitude,
        sequencia = 0, direcaoId = null, destino = "", horarioBaseSegundos = null
    )
    val candidatos = segmentos.filter { it.pontos.size >= 2 }.mapNotNull { segmento ->
        val doVeiculo = projetarNaPoligonal(posicao, segmento.pontos) ?: return@mapNotNull null
        if (doVeiculo.afastamentoMetros > AFASTAMENTO_MAXIMO_VEICULO_DETRO_M) return@mapNotNull null
        if (rumoGraus != null &&
            diferencaAngular(rumoGraus.toDouble(), doVeiculo.rumoTrechoGraus) > DIFERENCA_RUMO_MAXIMA_GRAUS
        ) {
            return@mapNotNull null
        }
        val doAlvo = projetarNaPoligonal(alvo, segmento.pontos, latitudeReferencia = posicao.latitude)
            ?: return@mapNotNull null
        if (doAlvo.afastamentoMetros > afastamentoMaximoAlvo) return@mapNotNull null
        val faltam = doAlvo.distanciaAoInicioMetros - doVeiculo.distanciaAoInicioMetros
        when {
            faltam > 0 -> PontoDeEmbarque.Adiante(parada, metrosUsuarioAoAlvo, faltam)
            rumoGraus != null -> PontoDeEmbarque.JaPassou(parada, metrosUsuarioAoAlvo, -faltam)
            else -> null
        }
    }
    return candidatos.filterIsInstance<PontoDeEmbarque.Adiante>().minByOrNull { it.metrosAtePonto }
        ?: candidatos.firstOrNull()
}

/** O alvo está a uma distância razoável de algum sentido do traçado? */
internal fun alvoNoTracado(
    alvo: PontoGeografico,
    segmentos: List<SegmentoTracado>,
    afastamentoMaximo: Double = AFASTAMENTO_MAXIMO_ALVO_DETRO_M
): Boolean = segmentos.any { segmento ->
    projetarNaPoligonal(alvo, segmento.pontos)?.let { it.afastamentoMetros <= afastamentoMaximo } == true
}

/** Afastamento do alvo ao traçado mais próximo, em metros (ou null sem traçado). */
internal fun afastamentoAoTracado(alvo: PontoGeografico, segmentos: List<SegmentoTracado>): Double? =
    segmentos.mapNotNull { projetarNaPoligonal(alvo, it.pontos)?.afastamentoMetros }.minOrNull()
