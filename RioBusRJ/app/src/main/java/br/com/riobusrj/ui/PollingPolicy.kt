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

    /**
     * Ritmo fixo das consultas: o passo com que o Worker busca posição nova na
     * Prefeitura (PASSO_SPPO_MS, 15 s). Até a 2.1.5 dava para escolher 15, 30
     * ou 60 s, mas consultar mais rápido que o Worker só repetia a mesma
     * resposta, e mais devagar só atrasava o mapa sem economia que importasse.
     */
    const val INTERVALO_SEGUNDOS = 15

    /** Teto para o mínimo que o Worker pode impor pelo `/config`. */
    const val INTERVALO_MAX_SEGUNDOS = 60

    /**
     * Piso do DETRO. A origem publica posição nova a cada poucos minutos (medido
     * em 23/09/2026: as coordenadas ficam iguais por 2 a 3 min seguidos), e o
     * Worker ainda guarda cada resposta em cache. Consultar a cada 15 s só
     * repetia o mesmo dado e gastava bateria e cota do Worker à toa.
     */
    const val INTERVALO_MIN_DETRO_SEGUNDOS = 60

    /**
     * Espera curta quando a rodada NÃO começou por já haver outra em curso.
     * Sem isto o relógio do ciclo não avança, o tempo restante fica negativo e
     * o laço giraria sem parar até a rodada anterior terminar.
     */
    const val RETENTATIVA_MS = 1_000L

    /**
     * @param redeMedida dados móveis E a opção "economizar dados móveis" ligada:
     *   aí o intervalo dobra. Sem a opção, 15 s em qualquer rede.
     */
    fun intervaloEfetivoMs(
        minimoRemotoSegundos: Int,
        redeMedida: Boolean
    ): Long {
        val segundos = minimoRemotoSegundos.coerceIn(INTERVALO_SEGUNDOS, INTERVALO_MAX_SEGUNDOS)
        return segundos * 1_000L * if (redeMedida) 2 else 1
    }

    /** O ritmo do DETRO: o mesmo da frota, mas nunca abaixo do piso. */
    fun intervaloDetroMs(intervaloMs: Long): Long =
        maxOf(intervaloMs, INTERVALO_MIN_DETRO_SEGUNDOS * 1_000L)

    /**
     * @param intervaloDetroMs ritmo próprio do DETRO (ver [intervaloDetroMs]).
     * @param ocioso sem conexão ou sem linhas: nada a fazer neste ciclo. Dorme
     *   o intervalo inteiro como teto de segurança — mudanças de rede ou de
     *   seleção acordam o laço antes disso.
     * @param rodadaIgnorada a rodada não começou porque já havia uma em curso.
     */
    fun proximoDelayMs(
        intervaloMs: Long,
        temDetro: Boolean,
        temPrefeitura: Boolean,
        ultimaDetroMs: Long,
        ultimaPrefeituraMs: Long,
        agoraMs: Long,
        ocioso: Boolean,
        rodadaIgnorada: Boolean = false,
        intervaloDetroMs: Long = intervaloMs
    ): Long {
        if (ocioso) return intervaloMs
        if (rodadaIgnorada) return RETENTATIVA_MS
        val restantes = buildList {
            if (temDetro) add(intervaloDetroMs - (agoraMs - ultimaDetroMs))
            if (temPrefeitura) add(intervaloMs - (agoraMs - ultimaPrefeituraMs))
        }
        val teto = maxOf(intervaloMs, if (temDetro) intervaloDetroMs else 0L)
        val menor = restantes.minOrNull() ?: return intervaloMs
        return menor.coerceIn(RETENTATIVA_MS, teto)
    }
}
