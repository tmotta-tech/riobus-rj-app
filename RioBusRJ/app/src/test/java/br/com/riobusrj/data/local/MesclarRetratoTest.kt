package br.com.riobusrj.data.local

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.Veiculo
import org.junit.Assert.assertEquals
import org.junit.Test

class MesclarRetratoTest {

    private fun onibus(prefixo: String, gps: Long, recebido: Long, lat: Double = -22.9) =
        Veiculo(prefixo, lat, -43.2, 20.0, gps, "380", fonte = Fonte.SPPO, recebidoEmMs = recebido)

    @Test
    fun `fica com a posicao mais nova e o recebimento mais recente`() {
        val antigo = onibus("C47888", gps = 1_000, recebido = 5_000, lat = -22.1)
        val novo = onibus("C47888", gps = 2_000, recebido = 6_000, lat = -22.2)
        assertEquals(listOf(novo), mesclarRetrato(listOf(antigo), listOf(novo)))
    }

    @Test
    fun `posicao mais velha nao substitui, mas renova o recebimento`() {
        val atual = onibus("C47888", gps = 2_000, recebido = 5_000, lat = -22.2)
        val velho = onibus("C47888", gps = 1_000, recebido = 9_000, lat = -22.1)
        assertEquals(listOf(atual.copy(recebidoEmMs = 9_000)), mesclarRetrato(listOf(atual), listOf(velho)))
    }

    @Test
    fun `junta onibus diferentes dos dois lados`() {
        val a = onibus("A", gps = 1_000, recebido = 1_000)
        val b = onibus("B", gps = 1_000, recebido = 1_000)
        assertEquals(setOf("A", "B"), mesclarRetrato(listOf(a), listOf(b)).map { it.prefixo }.toSet())
    }

    private fun detro(lat: Double, rumo: Float?) =
        Veiculo("RJ120070", lat, -43.2, null, 0, "101C", fonte = Fonte.DETRO, direcaoGraus = rumo, rotaId = 1)

    @Test
    fun `DETRO parado sem rumo na colheita guarda o rumo derivado`() {
        val mesclado = mesclarRetrato(listOf(detro(-22.9, 90f)), listOf(detro(-22.9, null))).single()
        assertEquals(90f, mesclado.direcaoGraus)
    }

    @Test
    fun `DETRO que andou sem rumo na colheita deriva o rumo do movimento`() {
        val mesclado = mesclarRetrato(listOf(detro(-22.90, 90f)), listOf(detro(-22.89, null))).single()
        assertEquals(0f, mesclado.direcaoGraus!!, 1f)
    }
}
