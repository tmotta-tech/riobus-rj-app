package br.com.riobusrj

import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.StatusFonte
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.ui.AlertaChegadaPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertaChegadaPolicyTest {

    private val alerta = AlertaParada(
        linhaId = "S:100",
        linhaCodigo = "100",
        stopId = "P1",
        paradaNome = "Central",
        latitude = -22.9000,
        longitude = -43.1900,
        raioMetros = 500
    )

    @Test
    fun `onibus da linha entra no raio e dispara apenas uma vez`() {
        val veiculo = veiculo(Fonte.SPPO, "100", -22.9010, -43.1900)

        val primeira = AlertaChegadaPolicy.avaliar(listOf(alerta), listOf(veiculo), emptySet(), agoraMs = 1)
        val segunda = AlertaChegadaPolicy.avaliar(listOf(alerta), listOf(veiculo), primeira.dentro, agoraMs = 1)

        assertEquals(listOf(alerta), primeira.novos)
        assertTrue(segunda.novos.isEmpty())
    }

    @Test
    fun `mesmo codigo em outra fonte nao dispara alerta`() {
        val detro = veiculo(Fonte.DETRO, "100", -22.9010, -43.1900)

        val resultado = AlertaChegadaPolicy.avaliar(listOf(alerta), listOf(detro), emptySet(), agoraMs = 1)

        assertTrue(resultado.novos.isEmpty())
    }

    @Test
    fun `veiculo com recebimento antigo nao dispara alerta`() {
        val antigo = veiculo(Fonte.SPPO, "100", -22.9010, -43.1900).copy(recebidoEmMs = 1)

        val resultado = AlertaChegadaPolicy.avaliar(
            listOf(alerta), listOf(antigo), emptySet(), agoraMs = 60_001
        )

        assertTrue(resultado.novos.isEmpty())
    }

    @Test
    fun `veiculo sem timestamp GPS confiavel nao dispara alerta`() {
        val semTimestamp = veiculo(Fonte.SPPO, "100", -22.9010, -43.1900)
            .copy(timestampMs = 0, recebidoEmMs = 60_000)

        val resultado = AlertaChegadaPolicy.avaliar(
            listOf(alerta), listOf(semTimestamp), emptySet(), agoraMs = 60_000
        )

        assertTrue(resultado.novos.isEmpty())
    }

    @Test
    fun `fonte explicitamente stale nao dispara mesmo com ping recente`() {
        val veiculo = veiculo(Fonte.SPPO, "100", -22.9010, -43.1900)

        val resultado = AlertaChegadaPolicy.avaliar(
            listOf(alerta),
            listOf(veiculo),
            emptySet(),
            agoraMs = 1,
            statusFontes = mapOf(Fonte.SPPO to StatusFonte(EstadoFonte.STALE))
        )

        assertTrue(resultado.novos.isEmpty())
    }

    @Test
    fun `instabilidade breve preserva chegada e evita aviso duplicado ao voltar`() {
        val v1 = veiculo(Fonte.SPPO, "100", -22.9010, -43.1900).copy(timestampMs = 1_000, recebidoEmMs = 1_000)
        val fresh1 = AlertaChegadaPolicy.avaliar(
            listOf(alerta), listOf(v1), emptySet(), agoraMs = 1_000,
            statusFontes = mapOf(Fonte.SPPO to StatusFonte(EstadoFonte.FRESH, 1_000, 1))
        )
        assertEquals(listOf(alerta), fresh1.novos)

        val stale = AlertaChegadaPolicy.avaliar(
            listOf(alerta), listOf(v1), fresh1.dentro, agoraMs = 31_000,
            statusFontes = mapOf(Fonte.SPPO to StatusFonte(EstadoFonte.STALE)),
            vistoDentroEmMsAnterior = fresh1.vistoDentroEmMs
        )
        assertTrue(stale.novos.isEmpty())
        assertTrue(alerta.id in stale.dentro)

        val erro = AlertaChegadaPolicy.avaliar(
            listOf(alerta), emptyList(), stale.dentro, agoraMs = 61_000,
            statusFontes = mapOf(Fonte.SPPO to StatusFonte(EstadoFonte.ERROR)),
            vistoDentroEmMsAnterior = stale.vistoDentroEmMs
        )
        assertTrue(erro.novos.isEmpty())
        assertTrue(alerta.id in erro.dentro)

        val v2 = v1.copy(timestampMs = 91_000, recebidoEmMs = 91_000)
        val fresh2 = AlertaChegadaPolicy.avaliar(
            listOf(alerta), listOf(v2), erro.dentro, agoraMs = 91_000,
            statusFontes = mapOf(Fonte.SPPO to StatusFonte(EstadoFonte.FRESH, 91_000, 1)),
            vistoDentroEmMsAnterior = erro.vistoDentroEmMs
        )
        assertTrue("mesmo carro após instabilidade não deve avisar duas vezes", fresh2.novos.isEmpty())
        assertTrue(alerta.id in fresh2.dentro)

        // Saída real com fonte FRESH limpa o estado; retorno real dispara novo aviso.
        val saiu = AlertaChegadaPolicy.avaliar(
            listOf(alerta), emptyList(), fresh2.dentro, agoraMs = 121_000,
            statusFontes = mapOf(Fonte.SPPO to StatusFonte(EstadoFonte.FRESH, 121_000, 0)),
            vistoDentroEmMsAnterior = fresh2.vistoDentroEmMs
        )
        assertTrue(saiu.dentro.isEmpty())

        val v3 = v1.copy(timestampMs = 151_000, recebidoEmMs = 151_000)
        val voltou = AlertaChegadaPolicy.avaliar(
            listOf(alerta), listOf(v3), saiu.dentro, agoraMs = 151_000,
            statusFontes = mapOf(Fonte.SPPO to StatusFonte(EstadoFonte.FRESH, 151_000, 1)),
            vistoDentroEmMsAnterior = saiu.vistoDentroEmMs
        )
        assertEquals(listOf(alerta), voltou.novos)
    }

    private fun veiculo(fonte: Fonte, linha: String, latitude: Double, longitude: Double) = Veiculo(
        prefixo = "A1",
        latitude = latitude,
        longitude = longitude,
        velocidadeKmh = 20.0,
        timestampMs = 1,
        linhaCodigo = linha,
        fonte = fonte,
        recebidoEmMs = 1
    )
}
