package br.com.riobusrj.ui

import br.com.riobusrj.R
import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.StatusFonte
import org.junit.Assert.assertEquals
import org.junit.Test

class EstadoCabecalhoTest {

    private val comLinha = CabecalhoState(selecionadas = listOf(LinhaSelecionada.Sppo("100")))

    @Test
    fun `sem linha nenhuma o cabecalho fica em espera`() {
        assertEquals(EstadoCabecalho.EM_ESPERA, estadoCabecalho(CabecalhoState()))
    }

    @Test
    fun `sem conexao ganha de qualquer outro estado`() {
        val state = comLinha.copy(semConexao = true, atualizando = true)
        assertEquals(EstadoCabecalho.SEM_CONEXAO, estadoCabecalho(state))
    }

    @Test
    fun `buscando aparece durante a rodada`() {
        assertEquals(EstadoCabecalho.BUSCANDO, estadoCabecalho(comLinha.copy(atualizando = true)))
        assertEquals(
            EstadoCabecalho.BUSCANDO,
            estadoCabecalho(comLinha.copy(carregandoCatalogo = true))
        )
    }

    @Test
    fun `fonte defasada degrada para sinal atrasado sem virar erro`() {
        val state = comLinha.copy(
            statusFontes = mapOf(Fonte.SPPO to StatusFonte(EstadoFonte.STALE))
        )
        assertEquals(EstadoCabecalho.SINAL_ATRASADO, estadoCabecalho(state))
    }

    @Test
    fun `erro de fonte nao exibe ao vivo`() {
        val state = comLinha.copy(
            statusFontes = mapOf(Fonte.SPPO to StatusFonte(EstadoFonte.ERROR))
        )

        assertEquals(EstadoCabecalho.SINAL_ATRASADO, estadoCabecalho(state))
    }

    @Test
    fun `tudo em ordem mostra ao vivo`() {
        val state = comLinha.copy(
            statusFontes = mapOf(Fonte.SPPO to StatusFonte(EstadoFonte.FRESH))
        )
        assertEquals(EstadoCabecalho.AO_VIVO, estadoCabecalho(state))
    }

    @Test
    fun `DETRO sem horario do GPS mas com consulta em dia mostra ao vivo`() {
        val state = comLinha.copy(
            statusFontes = mapOf(Fonte.DETRO to StatusFonte(EstadoFonte.FRESH, semHorarioGps = true))
        )
        assertEquals(EstadoCabecalho.AO_VIVO, estadoCabecalho(state))
    }

    @Test
    fun `cada estado tem o rotulo do handoff`() {
        // Agora sao recursos: o teste fixa o MAPEAMENTO, e a redacao vive em
        // strings.xml, onde da para revisar e traduzir sem tocar em logica.
        assertEquals(R.string.cabecalho_ao_vivo, rotuloCabecalho(EstadoCabecalho.AO_VIVO))
        assertEquals(R.string.cabecalho_buscando, rotuloCabecalho(EstadoCabecalho.BUSCANDO))
        assertEquals(R.string.cabecalho_sinal_atrasado, rotuloCabecalho(EstadoCabecalho.SINAL_ATRASADO))
        assertEquals(R.string.cabecalho_sem_conexao, rotuloCabecalho(EstadoCabecalho.SEM_CONEXAO))
        assertEquals(R.string.cabecalho_em_espera, rotuloCabecalho(EstadoCabecalho.EM_ESPERA))
        // Cada estado tem rotulo proprio: nada de dois estados colidindo.
        val ids = EstadoCabecalho.entries.map(::rotuloCabecalho)
        assertEquals(ids.size, ids.toSet().size)
    }
}
