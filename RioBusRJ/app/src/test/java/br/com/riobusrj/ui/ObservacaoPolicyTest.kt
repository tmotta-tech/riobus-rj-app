package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.Veiculo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regra que impede o marcador de andar para trás no tempo — a causa do
 * "teletransporte" relatado em 28/08 — sem congelar por causa de relógio errado,
 * que foi o buraco achado na auditoria de 29/08.
 */
class ObservacaoPolicyTest {

    private val agora = 1_000_000L

    // --- ordem ---

    @Test
    fun `observacao mais nova nunca regride`() {
        assertFalse(ObservacaoPolicy.regrediu(v(gps = 1_000), v(gps = 2_000)))
    }

    @Test
    fun `snapshot com GPS mais antigo regride`() {
        // O caso real: o Worker devolve o último snapshot bom, de minutos atrás.
        assertTrue(ObservacaoPolicy.regrediu(v(gps = 2_000), v(gps = 1_000)))
    }

    @Test
    fun `carimbo igual nao e regressao`() {
        // BRT parado repete o mesmo datahora por horas: precisa continuar
        // passando, senão o marcador expira sozinho aos 10 min.
        assertFalse(ObservacaoPolicy.regrediu(v(gps = 1_000), v(gps = 1_000)))
    }

    @Test
    fun `o recebimento nao entra na decisao`() {
        // Ele é do relógio do Cloudflare quando o dado passa pelo Worker e do
        // aparelho quando vem direto. Comparar os dois é comparar relógios
        // diferentes; desvio entre eles viraria rejeição errada.
        assertFalse(ObservacaoPolicy.regrediu(v(gps = 1_000, recebido = 9_000), v(gps = 1_000, recebido = 1)))
        assertFalse(ObservacaoPolicy.regrediu(v(gps = 1_000, recebido = 1), v(gps = 1_000, recebido = 9_000)))
    }

    // --- normalização de carimbo no futuro ---

    @Test
    fun `carimbo no futuro vira o instante da observacao`() {
        val adiantado = v(gps = agora + 10 * 60_000)
        assertEquals(agora, ObservacaoPolicy.normalizar(adiantado, agora).timestampMs)
    }

    @Test
    fun `adiantamento dentro da tolerancia passa intacto`() {
        // Relógio do aparelho também erra; a tolerância existe para isso.
        val quase = v(gps = agora + ObservacaoPolicy.FUTURO_TOLERAVEL_MS - 1)
        assertSame(quase, ObservacaoPolicy.normalizar(quase, agora))
    }

    @Test
    fun `carimbo normal passa intacto`() {
        val normal = v(gps = agora - 30_000)
        assertSame(normal, ObservacaoPolicy.normalizar(normal, agora))
    }

    @Test
    fun `depois de normalizar, a leitura seguinte nao fica presa`() {
        // Era o congelamento: um GPS adiantado fixava a posição até o mundo
        // alcançar a hora inventada.
        val adiantado = ObservacaoPolicy.normalizar(v(gps = agora + 60 * 60_000), agora)
        val seguinte = ObservacaoPolicy.normalizar(v(gps = agora + 15_000), agora + 15_000)
        assertFalse(ObservacaoPolicy.regrediu(adiantado, seguinte))
    }

    private fun v(gps: Long, recebido: Long = 1_000L) = Veiculo(
        prefixo = "A1",
        latitude = -22.9,
        longitude = -43.2,
        velocidadeKmh = 20.0,
        timestampMs = gps,
        linhaCodigo = "371",
        fonte = Fonte.SPPO,
        recebidoEmMs = recebido
    )
}
