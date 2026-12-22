package br.com.riobusrj.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PollingPolicyTest {

    private fun delay(
        intervaloMs: Long = 15_000,
        temDetro: Boolean = true,
        temPrefeitura: Boolean = false,
        ultimaDetroMs: Long = 0,
        ultimaPrefeituraMs: Long = 0,
        agoraMs: Long = 0,
        ocioso: Boolean = false,
        rodadaIgnorada: Boolean = false
    ) = PollingPolicy.proximoDelayMs(
        intervaloMs, temDetro, temPrefeitura,
        ultimaDetroMs, ultimaPrefeituraMs, agoraMs, ocioso, rodadaIgnorada
    )

    @Test
    fun `intervalo fixo no passo do Worker, rede medida dobra e o minimo remoto vence`() {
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
        assertEquals(11_000, delay(intervaloMs = 15_000, ultimaDetroMs = 0, agoraMs = 4_000))
    }

    @Test
    fun `com duas fontes vale a que vence primeiro`() {
        val d = delay(
            intervaloMs = 30_000,
            temDetro = true, temPrefeitura = true,
            ultimaDetroMs = 0,          // faltam 20 s
            ultimaPrefeituraMs = 5_000, // faltam 25 s
            agoraMs = 10_000
        )
        assertEquals(20_000, d)
    }

    @Test
    fun `rodada ignorada tenta de novo em um segundo, sem girar em falso`() {
        // atualizarAgora devolve false quando já há rodada em curso; o relógio
        // do ciclo não avança, então o tempo restante fica negativo. Sem este
        // caso o laço giraria sem parar até a rodada anterior terminar.
        assertEquals(
            PollingPolicy.RETENTATIVA_MS,
            delay(ultimaDetroMs = 0, agoraMs = 999_000, rodadaIgnorada = true)
        )
    }

    @Test
    fun `atraso acumulado nunca vira espera negativa nem zero`() {
        assertEquals(
            PollingPolicy.RETENTATIVA_MS,
            delay(intervaloMs = 15_000, ultimaDetroMs = 0, agoraMs = 90_000)
        )
    }

    @Test
    fun `espera nunca passa do intervalo`() {
        // Relógio do ciclo no futuro (salto de relógio) não pode dormir demais.
        assertEquals(15_000, delay(intervaloMs = 15_000, ultimaDetroMs = 60_000, agoraMs = 0))
    }

    @Test
    fun `detro nunca e consultado mais rapido que o piso de um minuto`() {
        assertEquals(60_000, PollingPolicy.intervaloDetroMs(15_000))
        assertEquals(60_000, PollingPolicy.intervaloDetroMs(30_000))
        // Em rede medida o intervalo dobrado vale se passar do piso.
        assertEquals(120_000, PollingPolicy.intervaloDetroMs(120_000))
    }

    @Test
    fun `so detro dorme ate a vez dele e nao o intervalo da prefeitura`() {
        // DETRO rodou há 15 s num piso de 60 s: faltam 45 s, não 0.
        assertEquals(
            45_000,
            PollingPolicy.proximoDelayMs(
                intervaloMs = 15_000, temDetro = true, temPrefeitura = false,
                ultimaDetroMs = 0, ultimaPrefeituraMs = 0, agoraMs = 15_000,
                ocioso = false, intervaloDetroMs = 60_000
            )
        )
    }

    @Test
    fun `com prefeitura e detro a prefeitura continua no proprio ritmo`() {
        // Prefeitura rodou há 10 s (faltam 5 s); DETRO só daqui a 50 s.
        assertEquals(
            5_000,
            PollingPolicy.proximoDelayMs(
                intervaloMs = 15_000, temDetro = true, temPrefeitura = true,
                ultimaDetroMs = 0, ultimaPrefeituraMs = 0, agoraMs = 10_000,
                ocioso = false, intervaloDetroMs = 60_000
            )
        )
    }
}
