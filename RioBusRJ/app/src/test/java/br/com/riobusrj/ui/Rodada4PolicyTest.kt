package br.com.riobusrj.ui

import androidx.compose.ui.graphics.Color
import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.StatusFonte
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Rodada4PolicyTest {

    @Test
    fun `idade vai em segundos ate 59 e depois em minutos`() {
        assertEquals(Idade(8, false), idadeDe(referenciaMs = 0, agoraMs = 8_900))
        assertEquals(Idade(59, false), idadeDe(0, 59_999))
        assertEquals(Idade(2, true), idadeDe(0, 150_000))
        assertEquals(Idade(0, false), idadeDe(10_000, 0))
    }

    @Test
    fun `sinal atrasado conta a partir do gps mais velho entre as fontes atrasadas`() {
        val state = CabecalhoState(
            selecionadas = listOf(LinhaSelecionada.Sppo("100")),
            ultimaAtualizacaoMs = 900,
            statusFontes = mapOf(
                Fonte.SPPO to StatusFonte(EstadoFonte.STALE, dadosEmMs = 300),
                Fonte.BRT to StatusFonte(EstadoFonte.ERROR, dadosEmMs = 500)
            )
        )
        assertEquals(300L, referenciaIdade(state, EstadoCabecalho.SINAL_ATRASADO))
        assertEquals(900L, referenciaIdade(state, EstadoCabecalho.AO_VIVO))
    }

    @Test
    fun `destaque da busca ignora acento e caixa`() {
        assertEquals(10..13, faixaDestaque("Bananal ↔ Copacabana", "copa"))
        assertEquals(0..4, faixaDestaque("Méier", "meier"))
        assertNull(faixaDestaque("Centro", "copa"))
        assertNull(faixaDestaque("Centro", " "))
    }

    @Test
    fun `filtro por sistema descarta secoes vazias`() {
        val secoes = listOf(
            SecaoBusca("BRT", listOf(ItemBusca(LinhaSelecionada.Brt(), "BRT", "", Color.Black))),
            SecaoBusca("Rio", listOf(ItemBusca(LinhaSelecionada.Sppo("100"), "100", "", Color.Black)))
        )
        assertEquals(listOf("Rio"), filtrarSecoes(secoes, FiltroSistema.MUNICIPAL).map { it.nome })
        assertEquals(2, filtrarSecoes(secoes, FiltroSistema.TODAS).size)
        assertEquals(0, filtrarSecoes(secoes, FiltroSistema.INTERMUNICIPAL).size)
    }

    @Test
    fun `milhar usa espaco fino`() {
        assertEquals("1 284", formatarMilhar(1284))
        assertEquals("999", formatarMilhar(999))
    }
}
