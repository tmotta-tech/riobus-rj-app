package br.com.riobusrj.ui

import br.com.riobusrj.data.model.LinhaDetro
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.ResultadoWorker
import br.com.riobusrj.data.model.StatusFonte
import br.com.riobusrj.data.repository.VeiculosRepo
import br.com.riobusrj.data.repository.VeiculosRepository
import br.com.riobusrj.data.network.HttpStatusException
import br.com.riobusrj.data.network.RetryBackoffPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

private const val WORKER_BACKOFF_INICIAL_MS = 15_000L
private const val WORKER_BACKOFF_MAXIMO_MS = 5 * 60_000L
/** Até 3 linhas BRT específicas vale consultar filtrado; acima disso, a frota inteira custa menos chamadas. */
private const val MAX_LINHAS_BRT_FILTRADAS = 3

/** Encapsula Worker, fallback direto e concorrência limitada por origem. */
internal class MainViewModelFleetCollector(
    private val veiculosRepo: VeiculosRepo,
    private val agoraMs: () -> Long,
    private val workerHabilitado: Boolean,
    private val retryPolicy: RetryBackoffPolicy = RetryBackoffPolicy(
        initialDelayMillis = WORKER_BACKOFF_INICIAL_MS,
        maxDelayMillis = WORKER_BACKOFF_MAXIMO_MS
    )
) {
    /** Recuo exponencial: falha transitória começa em um ciclo e chega, no máximo, a 5 min. */
    private var workerForaAteMs = 0L
    private var falhasWorkerConsecutivas = 0
    private var proximoFallbackSppoEmMs = 0L

    suspend fun coletar(
        selecao: List<LinhaSelecionada>,
        detroLinhas: List<LinhaDetro>,
        incluirDetro: Boolean,
        incluirPrefeitura: Boolean,
        janelaSppoSegundos: Long
    ): List<Colheita> {
        return colherViaWorker(selecao, detroLinhas, janelaSppoSegundos)
            ?: colherDireto(selecao, detroLinhas, incluirDetro, incluirPrefeitura, janelaSppoSegundos)
    }

    private suspend fun colherDireto(
        selecao: List<LinhaSelecionada>,
        detroLinhas: List<LinhaDetro>,
        incluirDetro: Boolean,
        incluirPrefeitura: Boolean,
        janelaSppoSegundos: Long
    ): List<Colheita> = coroutineScope {
        val tarefas = mutableListOf<Deferred<Colheita>>()
        if (incluirDetro) {
            tarefas += async {
                colherDetroDireto(
                    detroLinhas,
                    selecao.filterIsInstance<LinhaSelecionada.Detro>()
                )
            }
        }
        if (incluirPrefeitura) {
            val codigosSppo = selecao.filterIsInstance<LinhaSelecionada.Sppo>()
                .map { it.codigo }.toSet()
            if (codigosSppo.isNotEmpty()) {
                tarefas += async { colherSppoDireto(codigosSppo, selecao, janelaSppoSegundos) }
            }
            val brts = selecao.filterIsInstance<LinhaSelecionada.Brt>()
            if (brts.isNotEmpty()) {
                tarefas += async { colherBrtDireto(brts) }
            }
        }
        tarefas.awaitAll()
    }

    /** null = Worker indisponível/em backoff → chamador usa as APIs diretas. */
    private suspend fun colherViaWorker(
        selecao: List<LinhaSelecionada>,
        detro: List<LinhaDetro>,
        janelaSppoSegundos: Long
    ): List<Colheita>? {
        if (!workerHabilitado || agoraMs() < workerForaAteMs) return null
        val linhasSppo = selecao.filterIsInstance<LinhaSelecionada.Sppo>()
        val codigosSppo = linhasSppo.map { it.codigo }.toSet()
        val brts = selecao.filterIsInstance<LinhaSelecionada.Brt>()
        return try {
            val resultado = veiculosRepo.buscarViaWorker(
                sppoCodigos = codigosSppo,
                brtTodos = brts.any { it.codigo == null },
                brtCodigos = brts.mapNotNull { it.codigo?.uppercase() }.toSet(),
                detroLinhas = detro
            )
            falhasWorkerConsecutivas = 0
            workerForaAteMs = 0L
            val status = statusWorker(resultado, selecao)
            val worker = Colheita(
                veiculos = resultado.veiculos,
                falhou = resultado.falhas.isNotEmpty() || status.values.any { it.estado == EstadoFonte.ERROR },
                sucessos = sucessosWorker(selecao, status),
                statusFontes = status
            )
            if (linhasSppo.isNotEmpty() && status[Fonte.SPPO]?.estado == EstadoFonte.ERROR) {
                listOf(worker, colherSppoDireto(codigosSppo, selecao, janelaSppoSegundos))
            } else {
                listOf(worker)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (erro: Exception) {
            val recuo = retryPolicy.delayMillis(
                attempt = falhasWorkerConsecutivas,
                retryAfterMillis = (erro as? HttpStatusException)?.retryAfterMillis
            )
            falhasWorkerConsecutivas++
            val agora = agoraMs()
            workerForaAteMs = if (recuo > Long.MAX_VALUE - agora) Long.MAX_VALUE else agora + recuo
            null
        }
    }

    private suspend fun colherDetroDireto(
        linhas: List<LinhaDetro>,
        selecao: List<LinhaSelecionada.Detro>
    ): Colheita {
        val veiculos = mutableListOf<Veiculo>()
        var falhou = false
        var teveSucesso = false
        for (lote in linhas.chunked(2)) {
            val resultados = coroutineScope {
                lote.map { linha ->
                    async { colher(Fonte.DETRO, selecao) { veiculosRepo.buscarDetro(linha) } }
                }.awaitAll()
            }
            resultados.forEach {
                veiculos += it.veiculos
                falhou = falhou || it.falhou
                teveSucesso = teveSucesso || !it.falhou
            }
        }
        val estado = when {
            teveSucesso && veiculos.isEmpty() -> EstadoFonte.EMPTY
            teveSucesso -> EstadoFonte.FRESH
            else -> EstadoFonte.ERROR
        }
        return Colheita(
            veiculos,
            falhou,
            if (teveSucesso) selecao else emptyList(),
            mapOf(Fonte.DETRO to StatusFonte(estado, agoraMs().takeIf { teveSucesso }, veiculos.size))
        )
    }

    private inline fun colher(
        fonte: Fonte,
        sucessos: List<LinhaSelecionada>,
        bloco: () -> List<Veiculo>
    ): Colheita = try {
        val veiculos = bloco()
        Colheita(
            veiculos,
            false,
            sucessos,
            mapOf(fonte to StatusFonte(
                if (veiculos.isEmpty()) EstadoFonte.EMPTY else EstadoFonte.FRESH,
                agoraMs(),
                veiculos.size
            ))
        )
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        Colheita(
            emptyList(),
            true,
            statusFontes = mapOf(fonte to StatusFonte(EstadoFonte.ERROR))
        )
    }

    private suspend fun colherBrtDireto(brts: List<LinhaSelecionada.Brt>): Colheita {
        val manterTodos = brts.any { it.codigo == null }
        val codigos = brts.mapNotNull { it.codigo?.uppercase() }.distinct()
        if (manterTodos || codigos.size > MAX_LINHAS_BRT_FILTRADAS) {
            val filtro = codigos.toSet()
            return colher(Fonte.BRT, brts) {
                val todos = veiculosRepo.buscarBrt(null)
                todos.filter { manterTodos || it.linhaCodigo.uppercase() in filtro }
            }
        }
        val veiculos = mutableListOf<Veiculo>()
        val atendidas = mutableSetOf<String>()
        var houveFalha = false
        for (codigo in codigos) {
            try {
                veiculos += veiculosRepo.buscarBrt(codigo)
                atendidas += codigo
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                houveFalha = true
            }
        }
        if (atendidas.isEmpty()) {
            return Colheita(
                emptyList(),
                falhou = true,
                statusFontes = mapOf(Fonte.BRT to StatusFonte(EstadoFonte.ERROR))
            )
        }
        val estado = when {
            houveFalha -> EstadoFonte.STALE
            veiculos.isEmpty() -> EstadoFonte.EMPTY
            else -> EstadoFonte.FRESH
        }
        val sucessos = brts.filter { it.codigo?.uppercase() in atendidas }
        return Colheita(
            veiculos = veiculos,
            falhou = houveFalha,
            sucessos = sucessos,
            statusFontes = mapOf(Fonte.BRT to StatusFonte(estado, agoraMs(), veiculos.size))
        )
    }

    private suspend fun colherSppoDireto(
        codigos: Set<String>,
        selecao: List<LinhaSelecionada>,
        janelaSppoSegundos: Long
    ): Colheita {
        // Espera entre consultas da ITS não é erro: preserva status e veículos atuais sem renovar horários.
        if (agoraMs() < proximoFallbackSppoEmMs) {
            return Colheita(emptyList(), falhou = false)
        }
        proximoFallbackSppoEmMs = agoraMs() + VeiculosRepository.INTERVALO_ITS_MS
        val linhasSppo = selecao.filterIsInstance<LinhaSelecionada.Sppo>()
        return try {
            val resultado = veiculosRepo.buscarSppoDetalhado(codigos, janelaSppoSegundos)
            val sucessos = linhasSppo.filter { it.codigo.uppercase() in resultado.linhasAtendidas }
            val estado = when {
                resultado.coberturaParcial -> EstadoFonte.STALE
                resultado.veiculos.isEmpty() -> EstadoFonte.EMPTY
                else -> EstadoFonte.FRESH
            }
            Colheita(
                veiculos = resultado.veiculos,
                falhou = false,
                sucessos = sucessos,
                statusFontes = mapOf(Fonte.SPPO to StatusFonte(estado, agoraMs(), resultado.veiculos.size))
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Colheita(
                emptyList(),
                falhou = true,
                statusFontes = mapOf(Fonte.SPPO to StatusFonte(EstadoFonte.ERROR))
            )
        }
    }

    /** Uma linha só conta como atendida se a fonte dela veio íntegra. */
    private fun sucessosWorker(
        selecao: List<LinhaSelecionada>,
        statusFontes: Map<Fonte, StatusFonte>
    ): List<LinhaSelecionada> = selecao.filter { linha ->
        when (statusFontes[linha.fonte]?.estado) {
            EstadoFonte.FRESH, EstadoFonte.EMPTY -> true
            else -> false
        }
    }

    /**
     * Estado por fonte a partir do campo estruturado do Worker.
     *
     * A versão anterior deduzia isso procurando "SPPO"/"BRT"/"DETRO" DENTRO da
     * mensagem de erro. Bastava o Worker reformatar `"SPPO: ${erro}"` para o
     * app passar a atribuir falhas à fonte errada, sem nada quebrar de forma
     * visível.
     *
     * Sem o campo estruturado sobra apenas uma pergunta que dá para responder
     * com honestidade: o Worker relatou alguma falha? Se sim, não há como saber
     * de qual fonte, e todas ficam em erro — pessimista, porém nunca atribuído
     * à fonte errada. Se não, resposta vazia é vazio VÁLIDO (fora de horário de
     * operação, frota sem GPS), que é diferente de erro e não pode ligar o
     * aviso de falha.
     */
    private fun statusWorker(
        resultado: ResultadoWorker,
        selecao: List<LinhaSelecionada>
    ): Map<Fonte, StatusFonte> {
        val falhaNaoAtribuivel = resultado.statusFontes.isEmpty() && resultado.falhas.isNotEmpty()
        return selecao.map { it.fonte }.toSet().associateWith { fonte ->
            resultado.statusFontes[fonte] ?: run {
                val quantidade = resultado.veiculos.count { it.fonte == fonte }
                StatusFonte(
                    estado = when {
                        falhaNaoAtribuivel -> EstadoFonte.ERROR
                        quantidade == 0 -> EstadoFonte.EMPTY
                        else -> EstadoFonte.FRESH
                    },
                    observadoEmMs = agoraMs().takeUnless { falhaNaoAtribuivel },
                    veiculos = quantidade
                )
            }
        }
    }

    private val LinhaSelecionada.fonte: Fonte
        get() = when (this) {
            is LinhaSelecionada.Sppo -> Fonte.SPPO
            is LinhaSelecionada.Brt -> Fonte.BRT
            is LinhaSelecionada.Detro -> Fonte.DETRO
        }
}
