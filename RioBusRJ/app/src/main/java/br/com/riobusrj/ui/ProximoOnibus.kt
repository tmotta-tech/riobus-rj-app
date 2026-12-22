package br.com.riobusrj.ui

import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import br.com.riobusrj.data.model.PontoGeografico
import br.com.riobusrj.data.model.SegmentoTracado
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.util.GeoUtils

/** A que o cartão se refere — decide o texto. */
internal enum class AlvoProximo {
    /** Parada do GTFS (SPPO/BRT). */
    PARADA,
    /** Lugar marcado pelo usuário no mapa (DETRO). */
    LOCAL_MARCADO,
    /** DETRO sem lugar marcado: o ponto do percurso mais perto do usuário. */
    PERCURSO
}

/** O ônibus do cartão fixo "Próximo no seu ponto". */
internal data class ProximoOnibus(
    val veiculo: Veiculo,
    val ponto: PontoDeEmbarque.Adiante,
    val minutos: Int,
    val faixa: FaixaChegada,
    val alvo: AlvoProximo = AlvoProximo.PARADA
)

/** DETRO sem lugar marcado: o usuário precisa estar a uma caminhada do percurso. */
private const val CAMINHADA_ATE_PERCURSO_DETRO_M = 500.0

/** GPS mais velho que isso não diz onde o ônibus está agora. */
private const val IDADE_MAXIMA_PROXIMO_MS = 3 * 60_000L

/**
 * Entre os ônibus acompanhados, o que chega primeiro ao ponto do usuário.
 *
 * É deliberadamente exigente, porque o cartão afirma "este vem para você":
 * só entra ônibus com rumo conhecido (do GPS ou das últimas posições), no
 * sentido certo, antes do ponto, com velocidade útil e sinal recente. Na
 * dúvida o cartão some — melhor nada do que apontar um ônibus indo embora.
 *
 * DETRO não tem paradas: vale o lugar marcado para a linha
 * ([locaisMarcados], pela chave da linha) ou, sem ele, o ponto do traçado
 * mais perto do usuário. [chaveDaLinhaDetro] liga o veículo à chave.
 */
internal fun proximoOnibus(
    veiculos: Collection<Veiculo>,
    usuario: PontoGeografico,
    paradasPorLinha: Map<String, List<ParadaLinhaGtfs>>,
    velocidadesMedias: Map<String, Double>,
    rumos: Map<String, Float>,
    agoraMs: Long,
    tracadosDetro: Map<String, List<SegmentoTracado>> = emptyMap(),
    locaisMarcados: Map<String, AlertaParada> = emptyMap(),
    chaveDaLinhaDetro: (Veiculo) -> String? = { null }
): ProximoOnibus? {
    // O afastamento do usuário ao traçado é o mesmo para todos os ônibus da
    // linha; projetá-lo uma vez por veículo era o grosso do custo no DETRO.
    val afastamentoPorLinha = HashMap<String, Double?>()
    return veiculos.asSequence()
        .filter { idadeObservacaoMs(it, agoraMs) <= IDADE_MAXIMA_PROXIMO_MS }
        .mapNotNull { veiculo ->
            val rumo = veiculo.direcaoGraus ?: rumos[veiculo.chave] ?: return@mapNotNull null
            val (ponto, alvo) = if (veiculo.fonte == Fonte.DETRO) {
                alvoDetro(veiculo, usuario, rumo, tracadosDetro, locaisMarcados, chaveDaLinhaDetro, afastamentoPorLinha)
            } else {
                val paradas = paradasPorLinha[chaveParadasDaLinha(veiculo)] ?: return@mapNotNull null
                (pontoDeEmbarque(veiculo, usuario, paradas, rumo) as? PontoDeEmbarque.Adiante) to AlvoProximo.PARADA
            }
            if (ponto == null) return@mapNotNull null
            val media = velocidadesMedias[veiculo.chave]
            val velocidade = velocidadeParaPrevisao(veiculo, media) ?: return@mapNotNull null
            val minutos = minutosAte(ponto.metrosAtePonto, veiculo, velocidade, agoraMs)
            ProximoOnibus(veiculo, ponto, minutos, faixaDeChegada(minutos, comMedia = media != null), alvo)
        }
        .minWithOrNull(compareBy<ProximoOnibus> { it.minutos }.thenBy { it.ponto.metrosAtePonto })
}

private fun alvoDetro(
    veiculo: Veiculo,
    usuario: PontoGeografico,
    rumo: Float,
    tracadosDetro: Map<String, List<SegmentoTracado>>,
    locaisMarcados: Map<String, AlertaParada>,
    chaveDaLinhaDetro: (Veiculo) -> String?,
    afastamentoPorLinha: MutableMap<String, Double?>
): Pair<PontoDeEmbarque.Adiante?, AlvoProximo> {
    val chave = chaveDaLinhaDetro(veiculo) ?: return null to AlvoProximo.PERCURSO
    val tracado = tracadosDetro[chave]?.takeIf { it.isNotEmpty() } ?: return null to AlvoProximo.PERCURSO
    val marcado = locaisMarcados[chave]
    if (marcado != null) {
        val lugar = PontoGeografico(marcado.latitude, marcado.longitude)
        val caminhada = GeoUtils.distanciaMetros(usuario.latitude, usuario.longitude, lugar.latitude, lugar.longitude)
        val ponto = aproximacaoPeloTracado(veiculo, lugar, tracado, rumo, marcado.paradaNome, caminhada)
        return (ponto as? PontoDeEmbarque.Adiante) to AlvoProximo.LOCAL_MARCADO
    }
    val afastamento = afastamentoPorLinha.getOrPut(chave) { afastamentoAoTracado(usuario, tracado) }
        ?: return null to AlvoProximo.PERCURSO
    if (afastamento > CAMINHADA_ATE_PERCURSO_DETRO_M) return null to AlvoProximo.PERCURSO
    val ponto = aproximacaoPeloTracado(
        veiculo, usuario, tracado, rumo, nomeAlvo = "", metrosUsuarioAoAlvo = afastamento,
        afastamentoMaximoAlvo = CAMINHADA_ATE_PERCURSO_DETRO_M
    )
    return (ponto as? PontoDeEmbarque.Adiante) to AlvoProximo.PERCURSO
}
