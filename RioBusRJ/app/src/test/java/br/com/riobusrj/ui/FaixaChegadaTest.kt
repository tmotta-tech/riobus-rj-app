package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.Veiculo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FaixaChegadaTest {

    @Test
    fun `com media a faixa e mais estreita que so com o ultimo ping`() {
        assertEquals(FaixaChegada(17, 26), faixaDeChegada(20, comMedia = true))
        assertEquals(FaixaChegada(15, 30), faixaDeChegada(20, comMedia = false))
    }

    @Test
    fun `faixa e assimetrica porque onibus atrasa mais do que adianta`() {
        val faixa = faixaDeChegada(20, comMedia = true)
        assertTrue(faixa.maximo - 20 > 20 - faixa.minimo)
    }

    @Test
    fun `onibus chegando vira menor ou igual a 1`() {
        assertEquals("≤1", faixaDeChegada(1, comMedia = true).texto)
    }

    @Test
    fun `faixa curta tem pelo menos um minuto de largura e nunca zero`() {
        val faixa = faixaDeChegada(2, comMedia = true)
        assertTrue(faixa.minimo >= 1)
        assertTrue(faixa.maximo > faixa.minimo)
        assertEquals("3–6", faixaDeChegada(4, comMedia = false).texto)
    }

    @Test
    fun `mais de uma hora vira 60+`() {
        assertEquals("60+", faixaDeChegada(80, comMedia = true).texto)
        assertEquals("43–65", faixaDeChegada(50, comMedia = true).texto)
    }

    @Test
    fun `estimativa marca se a velocidade veio da media`() {
        val v = Veiculo(
            prefixo = "A1", latitude = -22.8600, longitude = -43.1729, velocidadeKmh = 30.0,
            timestampMs = 1L, linhaCodigo = "100", fonte = Fonte.SPPO
        )
        assertTrue(estimativaChegada(v, -22.9068, -43.1729, velocidadeMediaKmh = 30.0)!!.comMedia)
        assertFalse(estimativaChegada(v, -22.9068, -43.1729)!!.comMedia)
        assertEquals(FaixaChegada(9, 13), estimativaChegada(v, -22.9068, -43.1729, velocidadeMediaKmh = 30.0)!!.faixa)
    }
}
