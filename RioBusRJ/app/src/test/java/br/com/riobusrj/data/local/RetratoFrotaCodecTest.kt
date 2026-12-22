package br.com.riobusrj.data.local

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.Veiculo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RetratoFrotaCodecTest {

    @Test
    fun `ida e volta preserva todos os campos usados no mapa`() {
        val veiculo = Veiculo(
            prefixo = "C47888", latitude = -22.89, longitude = -43.21, velocidadeKmh = 31.0,
            timestampMs = 1_792_016_000_000L, linhaCodigo = "380", linhaNome = "380 - Praça XV",
            sentido = "V", fonte = Fonte.SPPO, direcaoGraus = 299f, rotaId = null,
            recebidoEmMs = 1_792_016_200_000L, paradoDesdeMs = 1_792_016_100_000L, sinalAtrasado = true
        )
        val retrato = RetratoFrota(1_792_016_300_000L, listOf(veiculo))

        assertEquals(retrato, RetratoFrotaCodec.decodificar(RetratoFrotaCodec.codificar(retrato)))
    }

    @Test
    fun `arquivo ilegivel ou de outra versao vale como sem retrato`() {
        assertNull(RetratoFrotaCodec.decodificar("não é json"))
        assertNull(RetratoFrotaCodec.decodificar("""{"versao":99,"salvoEmMs":1,"veiculos":[]}"""))
    }
}
