package br.com.riobusrj.ui

import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import br.com.riobusrj.data.model.PontoGeografico
import br.com.riobusrj.data.model.SegmentoTracado
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.model.StatusFonte
import br.com.riobusrj.util.GeoUtils
import kotlin.math.abs

internal data class ResultadoAlertas(
    val novos: List<AlertaParada>,
    val dentro: Set<String>,
    /** Minutos até o ponto, quando deu para calcular — vai no texto do aviso. */
    val minutos: Map<String, Int> = emptyMap(),
    /** Último instante confiável em que cada alerta esteve dentro (evita repetir aviso após STALE/ERROR breve). */
    val vistoDentroEmMs: Map<String, Long> = emptyMap()
)

/**
 * Quando avisar "o ônibus está chegando no seu ponto".
 *
 * Antes bastava qualquer ônibus da linha a 500 m do ponto — inclusive o que
 * ia no sentido contrário, o que já tinha passado e o que andava numa rua
 * paralela. Agora, com as paradas da linha em mãos, o ônibus precisa:
 *  1. estar sobre o percurso que passa pelo ponto marcado;
 *  2. andar no sentido desse percurso (rumo do GPS, ou das últimas posições);
 *  3. ter o ponto à frente, não atrás;
 *  4. chegar em até [MINUTOS_AVISO] min — ou, sem velocidade útil (parado no
 *     trânsito), estar a até o raio do alerta pelo percurso.
 * Sem rumo nenhum não há como saber o sentido, e o aviso não dispara.
 *
 * Sem as paradas (GTFS ausente), fica a regra antiga do raio, mas ainda
 * exigindo que o ônibus esteja indo NA DIREÇÃO do ponto quando há rumo.
 *
 * DETRO não tem paradas: o aviso é de um lugar marcado no mapa e o percurso
 * é o traçado da linha ([tracadosDetro], pela chave da linha). Como o DETRO
 * só atualiza a cada 60 s, o aviso sai mais cedo ([MINUTOS_AVISO_DETRO]) e
 * aceita um GPS mais velho.
 */
internal object AlertaChegadaPolicy {
    fun avaliar(
        alertas: List<AlertaParada>,
        veiculos: List<Veiculo>,
        dentroAnterior: Set<String>,
        agoraMs: Long = System.currentTimeMillis(),
        statusFontes: Map<Fonte, StatusFonte> = emptyMap(),
        paradasPorLinha: Map<String, List<ParadaLinhaGtfs>> = emptyMap(),
        velocidadesMedias: Map<String, Double> = emptyMap(),
        rumos: Map<String, Float> = emptyMap(),
        tracadosDetro: Map<String, List<SegmentoTracado>> = emptyMap(),
        vistoDentroEmMsAnterior: Map<String, Long> = emptyMap()
    ): ResultadoAlertas {
        val dentroAtual = HashSet<String>()
        val minutos = HashMap<String, Int>()
        val vistoDentroEmMs = HashMap<String, Long>()
        for (alerta in alertas) {
            val fonte = fonteDoAlerta(alerta) ?: continue
            val jaDentro = alerta.id in dentroAnterior
            val paradas = paradasPorLinha[chaveParadas(fonte, alerta.linhaCodigo)]
                ?.takeIf { lista -> lista.any { it.stopId == alerta.stopId } }
            val alvo = PontoGeografico(alerta.latitude, alerta.longitude)
            val tracado = tracadosDetro[alerta.linhaId]
                ?.takeIf { fonte == Fonte.DETRO && alvoNoTracado(alvo, it) }
            var entrou = false
            for (veiculo in veiculos) {
                if (!recente(veiculo, agoraMs, statusFontes) || !corresponde(alerta, fonte, veiculo)) continue
                val rumo = veiculo.direcaoGraus ?: rumos[veiculo.chave]
                val chegada = when {
                    tracado != null -> peloTracado(alerta, alvo, veiculo, tracado, rumo, velocidadesMedias[veiculo.chave], jaDentro, agoraMs)
                    paradas != null -> pelaRota(alerta, veiculo, paradas, rumo, velocidadesMedias[veiculo.chave], jaDentro, agoraMs)
                    else -> peloRaio(alerta, veiculo, rumo, jaDentro)
                } ?: continue
                entrou = true
                chegada.minutos?.let { m -> minutos[alerta.id] = minOf(m, minutos[alerta.id] ?: m) }
            }
            if (entrou) {
                dentroAtual += alerta.id
                vistoDentroEmMs[alerta.id] = agoraMs
            } else if (jaDentro) {
                val status = statusFontes[fonte]
                // Sem horário de GPS não dá para saber se o ônibus saiu ou só faltou na rodada.
                val fonteInstavel = status?.estado == EstadoFonte.STALE ||
                    status?.estado == EstadoFonte.ERROR || status?.semHorarioGps == true
                if (fonteInstavel) {
                    val ultimaVez = vistoDentroEmMsAnterior[alerta.id] ?: agoraMs
                    if (agoraMs - ultimaVez in 0..JANELA_GRACA_INSTABILIDADE_MS) {
                        dentroAtual += alerta.id
                        vistoDentroEmMs[alerta.id] = ultimaVez
                    }
                }
            }
        }
        return ResultadoAlertas(
            novos = alertas.filter { it.id in dentroAtual && it.id !in dentroAnterior },
            dentro = dentroAtual,
            minutos = minutos.filterKeys { it in dentroAtual },
            vistoDentroEmMs = vistoDentroEmMs
        )
    }

    private class Chegada(val minutos: Int?)

    private fun pelaRota(
        alerta: AlertaParada,
        veiculo: Veiculo,
        paradas: List<ParadaLinhaGtfs>,
        rumo: Float?,
        media: Double?,
        jaDentro: Boolean,
        agoraMs: Long
    ): Chegada? {
        if (rumo == null) return null
        val aproximacao = aproximacaoDaParada(veiculo, alerta.stopId, paradas, rumo)
            as? PontoDeEmbarque.Adiante ?: return null
        return porTempoOuDistancia(aproximacao.metrosAtePonto, alerta, veiculo, media, jaDentro, MINUTOS_AVISO, agoraMs)
    }

    private fun peloTracado(
        alerta: AlertaParada,
        alvo: PontoGeografico,
        veiculo: Veiculo,
        tracado: List<SegmentoTracado>,
        rumo: Float?,
        media: Double?,
        jaDentro: Boolean,
        agoraMs: Long
    ): Chegada? {
        if (rumo == null) return null
        val aproximacao = aproximacaoPeloTracado(veiculo, alvo, tracado, rumo, alerta.paradaNome)
            as? PontoDeEmbarque.Adiante ?: return null
        return porTempoOuDistancia(aproximacao.metrosAtePonto, alerta, veiculo, media, jaDentro, MINUTOS_AVISO_DETRO, agoraMs)
    }

    private fun porTempoOuDistancia(
        metros: Double,
        alerta: AlertaParada,
        veiculo: Veiculo,
        media: Double?,
        jaDentro: Boolean,
        minutosAviso: Int,
        agoraMs: Long
    ): Chegada? {
        val velocidade = velocidadeParaPrevisao(veiculo, media)
        // Histerese: quem já avisou só "sai" com folga, senão um ônibus
        // oscilando em torno do limite avisaria de novo a cada consulta.
        val folga = if (jaDentro) FOLGA_SAIDA else 1.0
        return if (velocidade != null) {
            val minutos = minutosAte(metros, veiculo, velocidade, agoraMs)
            Chegada(minutos).takeIf { minutos <= minutosAviso * folga }
        } else {
            Chegada(null).takeIf { metros <= alerta.raioMetros * folga }
        }
    }

    private fun peloRaio(alerta: AlertaParada, veiculo: Veiculo, rumo: Float?, jaDentro: Boolean): Chegada? {
        val distancia = GeoUtils.distanciaMetros(alerta.latitude, alerta.longitude, veiculo.latitude, veiculo.longitude)
        val folga = if (jaDentro) FOLGA_SAIDA else 1.0
        if (distancia > alerta.raioMetros * folga) return null
        if (rumo != null && distancia > PERTO_DEMAIS_PARA_RUMO_M) {
            val paraOPonto = GeoUtils.rumoGraus(veiculo.latitude, veiculo.longitude, alerta.latitude, alerta.longitude)
            if (diferencaAngular(rumo, paraOPonto) > DIFERENCA_RUMO_RAIO_GRAUS) return null
        }
        return Chegada(null)
    }

    private fun recente(veiculo: Veiculo, agoraMs: Long, statusFontes: Map<Fonte, StatusFonte>): Boolean {
        if (veiculo.fonte == Fonte.DETRO) {
            // A origem não manda o horário do GPS: vale a idade de quando o Worker
            // recebeu a posição — só erro de fonte descarta.
            return statusFontes[Fonte.DETRO]?.estado != EstadoFonte.ERROR &&
                veiculo.recebidoEmMs > 0 && idadeObservacaoMs(veiculo, agoraMs) <= MAX_IDADE_OBSERVACAO_DETRO_MS
        }
        return statusFontes[veiculo.fonte]?.estado.let { it == null || it == EstadoFonte.FRESH } &&
            veiculo.recebidoEmMs > 0 && agoraMs - veiculo.recebidoEmMs <= MAX_IDADE_RECEBIMENTO_MS &&
            veiculo.timestampMs > 0 && agoraMs - veiculo.timestampMs in 0..MAX_IDADE_GPS_MS
    }

    internal fun fonteDoAlerta(alerta: AlertaParada): Fonte? = when {
        alerta.linhaId.startsWith("S:") -> Fonte.SPPO
        alerta.linhaId.startsWith("B:") -> Fonte.BRT
        alerta.linhaId.startsWith("D:") -> Fonte.DETRO
        else -> null
    }

    private fun corresponde(alerta: AlertaParada, fonte: Fonte, veiculo: Veiculo): Boolean {
        if (veiculo.fonte != fonte || !veiculo.linhaCodigo.equals(alerta.linhaCodigo, true)) return false
        // DETRO: o mesmo código pode ser de outra linha (P135 de Barra Mansa e de
        // Resende). Com as linhas internas guardadas no aviso, só elas valem.
        if (fonte != Fonte.DETRO || alerta.detroLinhas.isEmpty()) return true
        val internas = alerta.detroLinhas.mapNotNullTo(HashSet()) { it.split(":").getOrNull(1)?.toLongOrNull() }
        return veiculo.rotaId == null || veiculo.rotaId in internas
    }

    private fun diferencaAngular(a: Float, b: Float): Float {
        val d = abs(((a - b) % 360f + 360f) % 360f)
        return if (d > 180f) 360f - d else d
    }

    /** Antecedência do aviso: dá tempo de descer e chegar ao ponto. */
    const val MINUTOS_AVISO = 5

    /** DETRO: uma posição por minuto — o ônibus anda ~1 km entre duas. */
    const val MINUTOS_AVISO_DETRO = 8

    private const val FOLGA_SAIDA = 1.5
    private const val DIFERENCA_RUMO_RAIO_GRAUS = 90f

    /** Colado no ponto, a direção "para o ponto" vira ruído; não filtra. */
    private const val PERTO_DEMAIS_PARA_RUMO_M = 60.0
    private const val MAX_IDADE_RECEBIMENTO_MS = 30_000L
    private const val MAX_IDADE_GPS_MS = 2 * 60_000L
    private const val MAX_IDADE_OBSERVACAO_DETRO_MS = 3 * 60_000L
    /** Prazo máximo para preservar um alerta já disparado durante STALE/ERROR sem renotificar. */
    private const val JANELA_GRACA_INSTABILIDADE_MS = 3 * 60_000L
}
