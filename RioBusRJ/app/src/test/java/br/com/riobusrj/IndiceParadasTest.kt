package br.com.riobusrj

import br.com.riobusrj.data.source.IndiceParadas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IndiceParadasTest {

    private val metroLat = 1.0 / 111_320.0
    private val metroLon = metroLat / kotlin.math.cos(Math.toRadians(-22.9))

    /** Uma linha do `gtfs_stops.tsv`: codigo, direcao, destino, sequencia, stopId, nome, lat, lon, horario. */
    private fun linha(codigo: String, direcao: Int, destino: String, stopId: String, nome: String, norte: Double, leste: Double = 0.0) =
        listOf(codigo, direcao, destino, 1, stopId, nome, -22.9 + norte * metroLat, -43.2 + leste * metroLon, "").joinToString("\t")

    private val indice = IndiceParadas.ler(
        sequenceOf(
            linha("100", 0, "Central", "P1", "Praça", 0.0),
            linha("100", 1, "Leblon", "P1", "Praça", 0.0),
            linha("sv90", 0, "Leme", "P1", "Praça", 0.0),
            linha("100", 0, "Central", "P2", "Rua A", 300.0),
            linha("200", 0, "Barra", "P3", "Longe", 3_000.0),
            "linha quebrada",
            linha("100", 0, "Central", "P1", "Praça", 0.0) // repetida (outra viagem)
        )
    )

    @Test
    fun `junta as linhas e os sentidos de cada parada`() {
        val praca = indice.parada("P1")!!
        assertEquals("Praça", praca.nome)
        assertEquals(listOf("100", "SV90"), praca.linhas)
        assertEquals(3, praca.passagens.size)
        assertEquals(3, indice.tamanho)
        assertNull(indice.parada("nao-existe"))
    }

    @Test
    fun `acha paradas perto em ordem de distancia`() {
        val perto = indice.paradasPerto(-22.9 + 100 * metroLat, -43.2, raioMetros = 500.0)
        assertEquals(listOf("P1", "P2"), perto.map { it.first.stopId })
        assertEquals(100.0, perto[0].second, 2.0)
        assertEquals(200.0, perto[1].second, 2.0)
    }

    @Test
    fun `respeita o raio e o maximo`() {
        assertEquals(listOf("P1"), indice.paradasPerto(-22.9, -43.2, raioMetros = 150.0).map { it.first.stopId })
        assertEquals(1, indice.paradasPerto(-22.9, -43.2, raioMetros = 500.0, maximo = 1).size)
        assertTrue(indice.paradasPerto(-22.9 - 0.05, -43.2, raioMetros = 500.0).isEmpty())
    }

    @Test
    fun `nao perde parada na borda das celulas`() {
        // Paradas espalhadas a leste e oeste: todas a menos do raio precisam aparecer.
        val linhas = (-20..20).map { i -> linha("100", 0, "X", "L$i", "L$i", 0.0, leste = i * 60.0) }
        val leste = IndiceParadas.ler(linhas.asSequence())
        val achadas = leste.paradasPerto(-22.9, -43.2, raioMetros = 700.0, maximo = 100)
        assertEquals((-11..11).map { "L$it" }.toSet(), achadas.map { it.first.stopId }.toSet())
    }
}
