package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte

/**
 * Quanto tempo o marcador leva para ir da posição antiga até a nova.
 *
 * Até a 2.1.11 era sempre 1,2 s: um ônibus que andou 300 m entre dois pings
 * cruzava a tela a ~900 km/h e depois ficava parado até o ping seguinte. Agora
 * o deslize dura o mesmo que o ônibus levou para andar aquilo — o intervalo
 * entre as duas últimas posições que este marcador recebeu —, então ele chega
 * mais ou menos quando a próxima posição deve chegar e parece andar sem parar.
 *
 * O preço é o atraso: o marcador fica até um intervalo atrás da última posição
 * recebida. Por isso há teto por fonte (o DETRO publica a cada ~2 min; a
 * Prefeitura, em segundos) e salto direto quando o deslocamento não é de ônibus
 * andando (GPS que pulou, ônibus que voltou depois de muito tempo).
 */
internal object DeslizePolicy {

    /** Piso: deslocamento curto ou ping logo depois do outro. Era a duração fixa de antes. */
    const val MINIMO_MS = 1_200L

    /** Prefeitura (SPPO e BRT): o app consulta a cada 15 s; a posição muda a cada 15 a 60 s. */
    const val MAXIMO_PREFEITURA_MS = 30_000L

    /**
     * DETRO: a origem muda a posição da frota inteira de uma vez, a cada 86 a
     * 129 s (medido em 09/11/2026, 23 ônibus de 6 linhas), com saltos de 820 m
     * na mediana e até 3,8 km na estrada.
     */
    const val MAXIMO_DETRO_MS = 120_000L

    /** Primeiro deslize do marcador, sem intervalo medido ainda: um ciclo de consulta. */
    const val SEM_HISTORICO_PREFEITURA_MS = 15_000L
    const val SEM_HISTORICO_DETRO_MS = 90_000L

    /** Acima disto não é ônibus andando: vai direto, sem atravessar o mapa. */
    const val SALTO_DIRETO_PREFEITURA_METROS = 3_000.0

    /** Intermunicipal na estrada anda 3,8 km entre duas posições da origem. */
    const val SALTO_DIRETO_DETRO_METROS = 6_000.0

    /** 120 km/h: um deslize mais rápido que isto aparece como um salto mesmo. */
    private const val VELOCIDADE_MAXIMA_KMH = 120.0

    /**
     * @param desdeUltimaMudancaMs tempo desde a posição anterior deste marcador
     *   (null na primeira mudança depois de ele aparecer).
     * @return a duração em ms, ou 0 para ir direto.
     */
    fun duracaoMs(fonte: Fonte, desdeUltimaMudancaMs: Long?, distanciaMetros: Double): Long {
        if (distanciaMetros <= 0.0) return 0
        val detro = fonte == Fonte.DETRO
        if (distanciaMetros > if (detro) SALTO_DIRETO_DETRO_METROS else SALTO_DIRETO_PREFEITURA_METROS) return 0
        val maximo = if (detro) MAXIMO_DETRO_MS else MAXIMO_PREFEITURA_MS
        val medido = desdeUltimaMudancaMs
            ?: if (detro) SEM_HISTORICO_DETRO_MS else SEM_HISTORICO_PREFEITURA_MS
        // Deslocamento grande em pouco tempo: não deixa passar de 120 km/h,
        // mas também não estica além do teto (aí o ping atrasou, não o ônibus).
        val minimoPelaVelocidade = (distanciaMetros * 3_600.0 / VELOCIDADE_MAXIMA_KMH).toLong()
        return maxOf(medido, minimoPelaVelocidade, MINIMO_MS).coerceAtMost(maximo)
    }
}
