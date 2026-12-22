package br.com.riobusrj.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class CartaoInferiorTest {

    @Test
    fun `onibus tocado esconde o cartao de chegada`() {
        assertEquals(CartaoInferior.VEICULO, cartaoInferior(veiculoAberto = true, semVeiculos = false, proximo = true, filtro = true))
    }

    @Test
    fun `cartao de chegada esconde a faixa do filtro`() {
        assertEquals(CartaoInferior.PROXIMO, cartaoInferior(veiculoAberto = false, semVeiculos = false, proximo = true, filtro = true))
    }

    @Test
    fun `sem cartao de chegada a faixa do filtro volta`() {
        // Cartão desligado nas opções chega aqui como proximo = false.
        assertEquals(CartaoInferior.FILTRO, cartaoInferior(veiculoAberto = false, semVeiculos = false, proximo = false, filtro = true))
        assertEquals(CartaoInferior.NENHUM, cartaoInferior(veiculoAberto = false, semVeiculos = false, proximo = false, filtro = false))
    }

    @Test
    fun `aviso de nenhum onibus vence o cartao de chegada`() {
        assertEquals(CartaoInferior.SEM_VEICULOS, cartaoInferior(veiculoAberto = false, semVeiculos = true, proximo = true, filtro = false))
    }
}
