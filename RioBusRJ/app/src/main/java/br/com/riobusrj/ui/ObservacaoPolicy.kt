package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Veiculo

/**
 * Ordem entre duas observações do MESMO veículo.
 *
 * Existe por causa do "teletransporte" relatado: o ônibus saltava para trás no
 * mapa e voltava no ciclo seguinte. A frota era atualizada por sobrescrita
 * incondicional, e nem toda resposta é mais nova que a anterior:
 *
 * - o Worker serve o último snapshot bom quando a origem falha (até 10 min de
 *   idade) e o marca como `stale` — aplicá-lo por cima de uma posição atual
 *   joga o ônibus quilômetros para trás;
 * - quando a SPPO do Worker falha, a rodada traz DUAS colheitas (o snapshot do
 *   Worker e a consulta direta) e vencia a última da lista, não a mais nova;
 * - a janela SPPO é de 90 s e a origem entrega pings fora de ordem.
 *
 * A regra é que a posição exibida só anda para frente no tempo de observação.
 * Durante uma queda o marcador congela na última posição boa e vai perdendo
 * opacidade — que é a verdade — em vez de fingir movimento inventado.
 */
internal object ObservacaoPolicy {

    /**
     * Um carimbo mais à frente do que isto não é posição nova, é relógio errado.
     *
     * Quem decide é `timestampMs`, então um GPS adiantado congelaria o marcador
     * até o mundo alcançar a hora inventada. A tolerância é larga porque o
     * relógio do aparelho — a referência — também erra.
     */
    const val FUTURO_TOLERAVEL_MS = 2 * 60_000L

    /**
     * Normaliza carimbo no futuro para o instante da observação.
     *
     * Aplicado na entrada, antes de [regrediu], o veículo nunca chega a ficar
     * preso: a leitura seguinte terá carimbo maior e passa normalmente.
     */
    fun normalizar(veiculo: Veiculo, agoraMs: Long): Veiculo =
        if (veiculo.timestampMs > agoraMs + FUTURO_TOLERAVEL_MS) {
            veiculo.copy(timestampMs = agoraMs)
        } else {
            veiculo
        }

    /**
     * `true` quando [novo] descreve um instante ANTERIOR ao de [anterior] e
     * portanto não deve substituí-lo.
     *
     * Decide **só** por `timestampMs`, que é o relógio da origem do GPS e é o
     * mesmo carimbo venha o dado pelo Worker ou pela consulta direta — o Worker
     * repassa o `datahora` da fonte, não reescreve.
     *
     * `recebidoEmMs` ficou de fora de propósito, embora antes desempatasse: ele
     * é o relógio do Cloudflare quando o dado passa pelo Worker e o do aparelho
     * quando vem direto da fonte. Comparar os dois é comparar relógios
     * diferentes, e desvio entre eles vira rejeição errada. O que o desempate
     * protegia — o BRT parado, que repete o mesmo `datahora` por horas, não
     * podendo ser rejuvenescido por um snapshot velho — passou a ser feito
     * guardando o MAIOR `recebidoEmMs` ao aceitar, em FrotaStateReducer.
     */
    fun regrediu(anterior: Veiculo, novo: Veiculo): Boolean =
        novo.timestampMs < anterior.timestampMs
}
