package br.com.riobusrj.ui

/**
 * Quanto o laço de polling deve dormir até a próxima rodada útil.
 *
 * Antes o laço acordava a cada 5 s incondicionalmente, mesmo sem linhas
 * selecionadas, sem conexão, ou com intervalo efetivo de 120 s — 24 despertares
 * inúteis por ciclo. Aqui o tempo sai do que realmente falta.
 *
 * Extraído como função pura para poder ser testado sem relógio de verdade.
 */
internal object PollingPolicy {

    const val INTERVALO_MIN_SEGUNDOS = 15
    const val INTERVALO_MAX_SEGUNDOS = 60

    /**
     * Espera curta quando a rodada NÃO começou por já haver outra em curso.
     * Sem isto o relógio do ciclo não avança, o tempo restante fica negativo e
     * o laço giraria sem parar até a rodada anterior terminar.
     */
    const val RETENTATIVA_MS = 1_000L

    fun intervaloEfetivoMs(selecionadoSegundos: Int, redeMedida: Boolean): Long {
        val segundos = selecionadoSegundos.coerceIn(INTERVALO_MIN_SEGUNDOS, INTERVALO_MAX_SEGUNDOS)
        return segundos * 1_000L * if (redeMedida) 2 else 1
    }

    /**
     * @param ocioso sem conexão ou sem linhas: nada a fazer neste ciclo. Dorme
     *   o intervalo inteiro como teto de segurança — mudanças de rede ou de
     *   seleção acordam o laço antes disso.
     * @param ultimaRodadaMs quando a última rodada começou.
     * @param rodadaIgnorada a rodada não começou porque já havia uma em curso.
     */
    fun proximoDelayMs(
        intervaloMs: Long,
        ultimaRodadaMs: Long,
        agoraMs: Long,
        ocioso: Boolean,
        rodadaIgnorada: Boolean = false
    ): Long {
        if (ocioso) return intervaloMs
        if (rodadaIgnorada) return RETENTATIVA_MS
        return (intervaloMs - (agoraMs - ultimaRodadaMs)).coerceIn(RETENTATIVA_MS, intervaloMs)
    }
}
