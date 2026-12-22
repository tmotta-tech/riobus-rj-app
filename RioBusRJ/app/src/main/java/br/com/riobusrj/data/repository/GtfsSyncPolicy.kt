package br.com.riobusrj.data.repository

/**
 * Estado persistido da sincronização condicional do GTFS com o Worker,
 * amarrado à geração de arquivos que ele descreve (`generationId`). Nenhum
 * campo aqui é lido de rede ou disco por esta classe — só é dado.
 */
data class GtfsSyncState(
    val generationId: String? = null,
    val etag: String? = null,
    val contentDateMs: Long? = null,
    val checkedAtMs: Long? = null,
    /** Piso absoluto (epoch ms) antes do qual uma nova tentativa não deve ser feita. */
    val proximaTentativaPermitidaMs: Long? = null
)

/** Como a resposta HTTP da checagem condicional deve ser tratada. */
enum class GtfsCheckOutcome { NAO_MODIFICADO, ATUALIZADO, FALHA }

/**
 * Decisões puras da sincronização condicional do GTFS com o Worker: quando
 * vale a pena checar de novo, como interpretar 304/200/erro, e como traduzir
 * a idade do CONTEÚDO (não a data em que foi baixado) para o que a tela
 * mostra. Nada aqui toca rede, arquivo ou relógio do sistema — só compara
 * números, o que cabe num teste JVM de uma linha.
 */
object GtfsSyncPolicy {

    private const val DIA_MS = 24L * 60 * 60 * 1000

    /** Intervalo mínimo entre tentativas após uma falha, na ausência de um Retry-After maior. */
    const val FALHA_INTERVALO_MINIMO_MS = 6L * 60 * 60 * 1000

    /**
     * Uma checagem é devida quando:
     *  - existe um piso de retentativa (`proximaTentativaPermitidaMs`) e ele
     *    ainda não passou — falha recente ou Retry-After do servidor, e essa
     *    regra vence TODAS as outras, para não martelar o Worker; ou, na
     *    ausência desse piso,
     *  - nunca houve checagem (`checkedAtMs` nulo — geração sem metadata,
     *    migração de instalação antiga vinda do ArcGIS, ou bootstrap); ou
     *  - já se passaram `maxAgeDias` desde a última checagem; ou
     *  - o calendário do feed local está vencido E a última checagem já tem
     *    pelo menos 1 dia — o piso de 1 dia evita reabrir o app em Wi-Fi e
     *    martelar o Worker quando o PRÓPRIO feed aprovado no servidor está
     *    com o calendário vencido (o caso real de hoje: feed de 08/08 ainda é
     *    o mais novo aprovado, seu calendário pode vencer antes de a
     *    Prefeitura publicar o próximo).
     */
    fun deveVerificar(
        checkedAtMs: Long?,
        agoraMs: Long,
        maxAgeDias: Long,
        calendarioVencido: Boolean,
        proximaTentativaPermitidaMs: Long? = null
    ): Boolean {
        if (proximaTentativaPermitidaMs != null && agoraMs < proximaTentativaPermitidaMs) return false
        if (checkedAtMs == null) return true
        val decorridoMs = agoraMs - checkedAtMs
        if (decorridoMs >= maxAgeDias * DIA_MS) return true
        if (calendarioVencido && decorridoMs >= DIA_MS) return true
        return false
    }

    /**
     * Idade do CONTEÚDO (Last-Modified do feed), não da data em que o app o
     * baixou. `null` quando a data de conteúdo é desconhecida — nunca inventa
     * "0 dias" para não sugerir uma atualidade que não existe.
     */
    fun idadeConteudoDias(contentDateMs: Long?, agoraMs: Long): Long? {
        if (contentDateMs == null) return null
        return ((agoraMs - contentDateMs) / DIA_MS).coerceAtLeast(0L)
    }

    /** 304 não muda nada; 200 traz conteúdo novo; qualquer outro código é falha (503, 5xx, etc.). */
    fun outcomeParaCodigo(codigoHttp: Int): GtfsCheckOutcome = when (codigoHttp) {
        304 -> GtfsCheckOutcome.NAO_MODIFICADO
        200 -> GtfsCheckOutcome.ATUALIZADO
        else -> GtfsCheckOutcome.FALHA
    }

    /**
     * Um estado salvo só vale para a MESMA geração que ele descreve. Se o
     * manifesto atual apontar para outra — rollback, reinstalação, uma
     * geração antiga sem metadata (migração do ArcGIS/bootstrap) — o ETag e a
     * data de conteúdo salvos são descartados como se não existissem, e a
     * próxima checagem sai incondicional (sem `If-None-Match`), exatamente
     * como uma instalação nova.
     *
     * O piso de retentativa por falha (`proximaTentativaPermitidaMs`) é sobre
     * não martelar o SERVIDOR, não sobre em qual geração confiar — por isso
     * atravessa a troca de geração sem ser descartado.
     */
    fun estadoParaGeracao(generationIdAtual: String?, estadoSalvo: GtfsSyncState): GtfsSyncState =
        if (generationIdAtual != null && estadoSalvo.generationId == generationIdAtual) {
            estadoSalvo
        } else {
            GtfsSyncState(
                generationId = generationIdAtual,
                proximaTentativaPermitidaMs = estadoSalvo.proximaTentativaPermitidaMs
            )
        }
}
