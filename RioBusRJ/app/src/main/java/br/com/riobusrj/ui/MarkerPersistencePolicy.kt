package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo

/**
 * Ônibus sem notícia há mais que isto conta como inativo: esmaece e, com
 * "ocultar inativos", sai do mapa. Era 3 min; em 14/10/2026 a origem passou a
 * entregar parte da frota com o GPS de 5 a 15 min atrás, e o limite curto
 * apagava ônibus em serviço. Com 30 min, GPS lento nunca some.
 */
internal const val INATIVO_APOS_MS = 30 * 60_000L

/** Depois de inativo, o segundo degrau de esmaecimento. */
private const val MUITO_INATIVO_APOS_MS = 45 * 60_000L

/** Sem notícia há mais que isto, o ônibus sai do mapa (ver FrotaStateReducer). */
internal const val REMOVER_APOS_MS = 60 * 60_000L

/**
 * Idade máxima do GPS de um ônibus com [Veiculo.sinalAtrasado]. Mesmo teto do
 * Worker (MAX_IDADE_GPS_SPPO_ATRASADO_MS): passou disto, nem o atraso explica.
 */
internal const val IDADE_MAXIMA_SINAL_ATRASADO_MS = 30 * 60_000L

/**
 * Há quanto tempo a posição exibida foi medida.
 *
 * Antes contava só desde a CHEGADA do dado (`recebidoEmMs`): um ping com GPS de
 * 50 min que acabava de chegar aparecia com opacidade total, como ao vivo. Agora
 * soma o atraso com que ele chegou. As duas parcelas comparam relógios coerentes
 * — o atraso na chegada é carimbo da origem contra o relógio de quem recebeu, e o
 * resto é o relógio do aparelho contra o recebimento, como já era.
 *
 * DETRO fica só com o recebimento: o carimbo dela pode vir vazio ou impreciso.
 */
internal fun idadeObservacaoMs(veiculo: Veiculo, agoraMs: Long): Long {
    val desdeRecebimento = (agoraMs - veiculo.recebidoEmMs).coerceAtLeast(0)
    if (veiculo.fonte == Fonte.DETRO || veiculo.timestampMs <= 0 || veiculo.recebidoEmMs <= 0) {
        return desdeRecebimento
    }
    // Recebimento "no futuro" (relógio do Worker adiantado em relação ao
    // aparelho) não pode virar atraso inventado.
    val recebido = minOf(veiculo.recebidoEmMs, agoraMs)
    return desdeRecebimento + (recebido - veiculo.timestampMs).coerceAtLeast(0)
}

/**
 * A idade que decide se o marcador está ativo, esmaecido ou oculto.
 *
 * Para o ônibus que a origem publica com atraso, o GPS tem sempre 7 a 9 min e
 * não diz nada sobre estar ativo: o que diz é a fonte continuar trazendo ele.
 * Conta então desde a última vez que chegou ([Veiculo.recebidoEmMs], renovado a
 * cada consulta em que ele aparece). Quando para de transmitir, some da fonte e
 * passa a envelhecer como qualquer outro.
 */
internal fun idadeAtividadeMs(veiculo: Veiculo, agoraMs: Long): Long =
    if (veiculo.sinalAtrasado) {
        (agoraMs - veiculo.recebidoEmMs).coerceAtLeast(0)
    } else {
        idadeObservacaoMs(veiculo, agoraMs)
    }

/**
 * Quais ônibus do retrato salvo ao sair do mapa voltam ao abrir: só das linhas
 * selecionadas agora e só os que a rodada normal ainda manteria no mapa
 * ([REMOVER_APOS_MS]). A idade continua a real, então o esmaecimento vale igual.
 */
internal fun veiculosDoRetrato(
    veiculos: List<Veiculo>,
    selecionadas: List<LinhaSelecionada>,
    agoraMs: Long
): Map<String, Veiculo> = veiculos
    .filter { indiceDaLinha(selecionadas, it) >= 0 && idadeAtividadeMs(it, agoraMs) <= REMOVER_APOS_MS }
    .associateBy { it.chave }

internal fun selecionarMarcadores(
    veiculos: Collection<Veiculo>,
    ocultarInativos: Boolean,
    agoraMs: Long
): List<Veiculo> = veiculos.filter { veiculo ->
    !ocultarInativos || idadeAtividadeMs(veiculo, agoraMs) <= INATIVO_APOS_MS
}

internal fun alphaMarcador(veiculo: Veiculo, agoraMs: Long): Float {
    val idade = idadeAtividadeMs(veiculo, agoraMs)
    return when {
        idade > MUITO_INATIVO_APOS_MS -> 0.35f
        idade > INATIVO_APOS_MS -> 0.6f
        else -> 1f
    }
}
