package br.com.riobusrj

import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.data.model.Fonte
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

        val primeira = AlertaChegadaPolicy.avaliar(listOf(alerta), listOf(veiculo), emptySet())
        val segunda = AlertaChegadaPolicy.avaliar(listOf(alerta), listOf(veiculo), primeira.dentro)

        assertEquals(listOf(alerta), primeira.novos)
        assertTrue(segunda.novos.isEmpty())
    }

    @Test
    fun `mesmo codigo em outra fonte nao dispara alerta`() {

        val outraFonte = veiculo(Fonte.BRT, "100", -22.9010, -43.1900)

        val resultado = AlertaChegadaPolicy.avaliar(listOf(alerta), listOf(outraFonte), emptySet())

        assertTrue(resultado.novos.isEmpty())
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
