package br.com.riobusrj

import br.com.riobusrj.data.repository.GtfsCheckOutcome
import br.com.riobusrj.data.repository.GtfsSyncPolicy
import br.com.riobusrj.data.repository.GtfsSyncState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fase 5 da migração GTFS: separa a CADÊNCIA da checagem (idade de `checkedAt`)
 * da idade do CONTEÚDO (idade de `Last-Modified`).
 * Sem essa separação, um feed aprovado há 45 dias (o caso real de hoje) faria
 * o app rebaixar 25 MB toda vez que abrisse em Wi-Fi.
 */
class GtfsSyncPolicyTest {

    private val dia = 24L * 60 * 60 * 1000
    private val agora = 1_800_000_000_000L // instante fixo qualquer

    // ---- deveVerificar: cadência por checkedAt ----

    @Test
    fun `nunca checado antes esta sempre devido`() {
        assertTrue(
            GtfsSyncPolicy.deveVerificar(
                checkedAtMs = null, agoraMs = agora, maxAgeDias = 30, calendarioVencido = false
            )
        )
    }

    @Test
    fun `checagem recente dentro do prazo nao e devida`() {
        assertFalse(
            GtfsSyncPolicy.deveVerificar(
                checkedAtMs = agora - 5 * dia, agoraMs = agora, maxAgeDias = 30, calendarioVencido = false
            )
        )
    }

    @Test
    fun `checagem mais velha que maxAgeDias e devida`() {
        assertTrue(
            GtfsSyncPolicy.deveVerificar(
                checkedAtMs = agora - 31 * dia, agoraMs = agora, maxAgeDias = 30, calendarioVencido = false
            )
        )
    }

    @Test
    fun `checagem exatamente no limite de maxAgeDias e devida`() {
        assertTrue(
            GtfsSyncPolicy.deveVerificar(
                checkedAtMs = agora - 30 * dia, agoraMs = agora, maxAgeDias = 30, calendarioVencido = false
            )
        )
    }

    // ---- deveVerificar: calendário vencido com piso de 1 dia ----

    @Test
    fun `calendario vencido mas checado ha menos de um dia NAO forca nova checagem`() {
        // Piso de 1 dia: evita loop quando o PROPRIO feed aprovado no Worker
        // já está com o calendário vencido (o caso real: feed de 08/08 segue
        // sendo o mais novo aprovado até a Prefeitura publicar outro).
        assertFalse(
            GtfsSyncPolicy.deveVerificar(
                checkedAtMs = agora - 3 * 60 * 60 * 1000, // 3h atrás
                agoraMs = agora,
                maxAgeDias = 30,
                calendarioVencido = true
            )
        )
    }

    @Test
    fun `calendario vencido e checado ha mais de um dia forca nova checagem`() {
        assertTrue(
            GtfsSyncPolicy.deveVerificar(
                checkedAtMs = agora - 25 * 60 * 60 * 1000, // 25h atrás
                agoraMs = agora,
                maxAgeDias = 30,
                calendarioVencido = true
            )
        )
    }

    @Test
    fun `calendario em dia nunca forca checagem pelo motivo do calendario`() {
        assertFalse(
            GtfsSyncPolicy.deveVerificar(
                checkedAtMs = agora - 10 * dia, agoraMs = agora, maxAgeDias = 30, calendarioVencido = false
            )
        )
    }

    // ---- deveVerificar: recuo por falha (Retry-After / backoff mínimo) ----

    @Test
    fun `piso de retentativa no futuro bloqueia mesmo com tudo mais vencido`() {
        assertFalse(
            GtfsSyncPolicy.deveVerificar(
                checkedAtMs = null, // por si só forçaria checagem
                agoraMs = agora,
                maxAgeDias = 30,
                calendarioVencido = true,
                proximaTentativaPermitidaMs = agora + 60_000
            )
        )
    }

    @Test
    fun `piso de retentativa ja no passado nao bloqueia`() {
        assertTrue(
            GtfsSyncPolicy.deveVerificar(
                checkedAtMs = null,
                agoraMs = agora,
                maxAgeDias = 30,
                calendarioVencido = false,
                proximaTentativaPermitidaMs = agora - 1
            )
        )
    }

    @Test
    fun `constante de backoff minimo e seis horas`() {
        assertEquals(6L * 60 * 60 * 1000, GtfsSyncPolicy.FALHA_INTERVALO_MINIMO_MS)
    }

    // ---- idadeConteudoDias: idade de exibição ----

    @Test
    fun `idade de conteudo desconhecida e nula, nunca zero`() {
        assertNull(GtfsSyncPolicy.idadeConteudoDias(contentDateMs = null, agoraMs = agora))
    }

    @Test
    fun `idade de conteudo reflete Last-Modified, nao o instante do download`() {
        // Feed aprovado há 45 dias: mesmo baixado agora mesmo, a idade exibida é 45.
        val contentDateMs = agora - 45 * dia
        assertEquals(45L, GtfsSyncPolicy.idadeConteudoDias(contentDateMs, agoraMs = agora))
    }

    @Test
    fun `idade de conteudo nunca fica negativa por relogio adiantado`() {
        val contentDateNoFuturo = agora + dia
        assertEquals(0L, GtfsSyncPolicy.idadeConteudoDias(contentDateNoFuturo, agoraMs = agora))
    }

    // ---- outcomeParaCodigo: 304 vs 200 vs falha ----

    @Test
    fun `304 e sem mudanca`() {
        assertEquals(GtfsCheckOutcome.NAO_MODIFICADO, GtfsSyncPolicy.outcomeParaCodigo(304))
    }

    @Test
    fun `200 e atualizado`() {
        assertEquals(GtfsCheckOutcome.ATUALIZADO, GtfsSyncPolicy.outcomeParaCodigo(200))
    }

    @Test
    fun `503 404 e 500 sao falha`() {
        assertEquals(GtfsCheckOutcome.FALHA, GtfsSyncPolicy.outcomeParaCodigo(503))
        assertEquals(GtfsCheckOutcome.FALHA, GtfsSyncPolicy.outcomeParaCodigo(404))
        assertEquals(GtfsCheckOutcome.FALHA, GtfsSyncPolicy.outcomeParaCodigo(500))
    }

    // ---- estadoParaGeracao: metadata amarrada à geração ativa ----

    @Test
    fun `estado salvo da mesma geracao ativa e usado como esta`() {
        val salvo = GtfsSyncState(
            generationId = "g1", etag = "\"abc\"", contentDateMs = 123L, checkedAtMs = 456L
        )
        assertEquals(salvo, GtfsSyncPolicy.estadoParaGeracao("g1", salvo))
    }

    @Test
    fun `estado de outra geracao e descartado como ausente (rollback ou reinstalacao)`() {
        val salvo = GtfsSyncState(
            generationId = "geracao-antiga", etag = "\"abc\"", contentDateMs = 123L, checkedAtMs = 456L
        )
        val efetivo = GtfsSyncPolicy.estadoParaGeracao("geracao-nova", salvo)

        assertEquals("geracao-nova", efetivo.generationId)
        assertNull(efetivo.etag)
        assertNull(efetivo.contentDateMs)
        assertNull(efetivo.checkedAtMs)
    }

    @Test
    fun `geracao sem metadata migrada do ArcGIS ou do bootstrap forca checagem na proxima oportunidade`() {
        // Instalação anterior à Fase 5 (ArcGIS) ou bootstrap puro: nenhum
        // registro de sincronização existe ainda para a geração ativa.
        val semRegistro = GtfsSyncState()
        val efetivo = GtfsSyncPolicy.estadoParaGeracao("geracao-legada-sem-manifesto-de-sync", semRegistro)

        assertNull(efetivo.etag)
        assertTrue(
            "sem checkedAt a checagem deve ser devida imediatamente na proxima oportunidade",
            GtfsSyncPolicy.deveVerificar(
                checkedAtMs = efetivo.checkedAtMs,
                agoraMs = agora,
                maxAgeDias = 30,
                calendarioVencido = false
            )
        )
    }

    @Test
    fun `troca de geracao nao apaga o piso de retentativa por falha`() {
        // O recuo por falha é sobre não martelar o SERVIDOR, não sobre em
        // qual geração confiar — atravessa a troca de geração.
        val salvo = GtfsSyncState(
            generationId = "antiga",
            proximaTentativaPermitidaMs = agora + 3_600_000
        )
        val efetivo = GtfsSyncPolicy.estadoParaGeracao("nova", salvo)

        assertEquals(agora + 3_600_000, efetivo.proximaTentativaPermitidaMs)
    }
}
