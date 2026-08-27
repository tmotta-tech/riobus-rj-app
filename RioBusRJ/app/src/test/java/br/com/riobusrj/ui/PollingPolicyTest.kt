package br.com.riobusrj.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PollingPolicyTest {

    private fun delay(
        intervaloMs: Long = 15_000,
        ultimaRodadaMs: Long = 0,
        agoraMs: Long = 0,
        ocioso: Boolean = false,
        rodadaIgnorada: Boolean = false
    ) = PollingPolicy.proximoDelayMs(intervaloMs, ultimaRodadaMs, agoraMs, ocioso, rodadaIgnorada)

    @Test
    fun `rede medida dobra o intervalo e respeita os limites`() {
        assertEquals(15_000, PollingPolicy.intervaloEfetivoMs(15, false))
        assertEquals(30_000, PollingPolicy.intervaloEfetivoMs(15, true))
        assertEquals(60_000, PollingPolicy.intervaloEfetivoMs(60, false))
        // Fora da faixa é aparado, não aceito.
        assertEquals(15_000, PollingPolicy.intervaloEfetivoMs(1, false))
        assertEquals(60_000, PollingPolicy.intervaloEfetivoMs(3_600, false))
    }

    @Test
    fun `ocioso dorme o intervalo inteiro, nao um tick fixo`() {
        // Era aqui que estava o desperdício: sem conexão ou sem linhas, o laço
        // antigo acordava a cada 5 s sem nada a fazer.
        assertEquals(120_000, delay(intervaloMs = 120_000, ocioso = true))
    }

    @Test
    fun `dorme exatamente o que falta para a proxima rodada`() {
        // Rodou há 4 s num ciclo de 15 s: faltam 11 s.
        assertEquals(11_000, delay(intervaloMs = 15_000, ultimaRodadaMs = 0, agoraMs = 4_000))
    }

    @Test
    fun `rodada ignorada tenta de novo em um segundo, sem girar em falso`() {
        // atualizarAgora devolve false quando já há rodada em curso; o relógio
        // do ciclo não avança, então o tempo restante fica negativo. Sem este
        // caso o laço giraria sem parar até a rodada anterior terminar.
        assertEquals(
            PollingPolicy.RETENTATIVA_MS,
            delay(ultimaRodadaMs = 0, agoraMs = 999_000, rodadaIgnorada = true)
        )
    }

    @Test
    fun `atraso acumulado nunca vira espera negativa nem zero`() {
        assertEquals(
            PollingPolicy.RETENTATIVA_MS,
            delay(intervaloMs = 15_000, ultimaRodadaMs = 0, agoraMs = 90_000)
        )
    }

    @Test
    fun `espera nunca passa do intervalo`() {
        // Relógio do ciclo no futuro (salto de relógio) não pode dormir demais.
        assertEquals(15_000, delay(intervaloMs = 15_000, ultimaRodadaMs = 60_000, agoraMs = 0))
    }
}
