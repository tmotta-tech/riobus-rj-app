package br.com.riobusrj.data.repository

import br.com.riobusrj.BuildConfig
import br.com.riobusrj.data.model.LinhaDetro
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.model.ResultadoWorker
import br.com.riobusrj.data.model.StatusFonte
import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.AppConfigRemota
import br.com.riobusrj.data.network.getStringCapped
import br.com.riobusrj.data.source.BrtParser
import br.com.riobusrj.data.source.SppoParser
import br.com.riobusrj.data.source.WorkerParser
import br.com.riobusrj.data.source.AppConfigParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Repositório de posições em tempo real das três fontes.
 *
 * As URLs são montadas com HttpUrl.Builder (encode correto de query — nunca
 * concatenação de string com input do usuário → sem injeção de URL).
 *
 * Toda falha vira lista vazia + registro no callback de erro do chamador;
 * uma fonte fora do ar NUNCA derruba as outras.
 */
class VeiculosRepository(
    private val client: OkHttpClient,
    private val relogio: () -> Long = System::currentTimeMillis
) : VeiculosRepo {

    override suspend fun buscarConfigApp(): AppConfigRemota? = withContext(Dispatchers.IO) {
        if (BuildConfig.WORKER_URL.isBlank()) return@withContext null
        val url = BuildConfig.WORKER_URL.toHttpUrl().newBuilder()
            .addPathSegment("config")
            .build()
        AppConfigParser.parse(client.getStringCapped(url.toString()))
    }

    /** Tabela serviço → route_id da frota SPPO ao vivo, para achar linhas renumeradas no GTFS. */
    override suspend fun buscarServicosSppo(): Map<String, List<String>>? = withContext(Dispatchers.IO) {
        if (BuildConfig.WORKER_URL.isBlank()) return@withContext null
        val url = BuildConfig.WORKER_URL.toHttpUrl().newBuilder()
            .addPathSegments("sppo/servicos")
            .build()
        AliasesSppo.parseResposta(client.getStringCapped(url.toString()))
    }

    /**
     * Caminho preferencial: UMA chamada ao Worker agregador cobre as três
     * fontes, já filtradas no servidor — KBs em vez de MBs no 3G/4G.
     * Lança IOException se o Worker estiver fora; o chamador cai para as
     * APIs diretas (buscarSppo e buscarBrt pela ITS).
     */
    override suspend fun buscarViaWorker(
        sppoCodigos: Set<String>,
        brtTodos: Boolean,
        brtCodigos: Set<String>,
        detroLinhas: List<LinhaDetro>
    ): ResultadoWorker = withContext(Dispatchers.IO) {
        val lotesSppo = sppoCodigos.sorted().chunked(20)
        val lotesBrt = brtCodigos.sorted().chunked(20)
        val lotesDetro = detroLinhas
            .distinctBy { it.idEmpresa to it.idInterno }
            .chunked(20)
        val quantidade = maxOf(
            lotesSppo.size,
            lotesBrt.size,
            lotesDetro.size,
            if (brtTodos) 1 else 0
        )
        if (quantidade == 0) return@withContext ResultadoWorker(emptyList(), emptyList())

        val veiculos = mutableListOf<Veiculo>()
        val falhas = mutableListOf<String>()
        val statusFontes = mutableMapOf<Fonte, StatusFonte>()
        // Sequencial de propósito: seleções grandes não viram uma rajada contra
        // o Worker gratuito. Cada lote continua pequeno e explícito.
        repeat(quantidade) { indice ->
            val resultado = buscarLoteWorker(
                sppoCodigos = lotesSppo.getOrNull(indice).orEmpty(),
                brtTodos = brtTodos && indice == 0,
                brtCodigos = lotesBrt.getOrNull(indice).orEmpty(),
                detroLinhas = lotesDetro.getOrNull(indice).orEmpty()
            )
            veiculos += resultado.veiculos
            falhas += resultado.falhas
            resultado.statusFontes.forEach { (fonte, status) ->
                statusFontes[fonte] = statusFontes[fonte]
                    ?.let { combinarStatusFonte(it, status) } ?: status
            }
        }
        ResultadoWorker(veiculos.distinctBy { it.chave }, falhas.distinct(), statusFontes)
    }

    private fun buscarLoteWorker(
        sppoCodigos: List<String>,
        brtTodos: Boolean,
        brtCodigos: List<String>,
        detroLinhas: List<LinhaDetro>
    ): ResultadoWorker {
        val b = BuildConfig.WORKER_URL.toHttpUrl().newBuilder()
            .addPathSegment("veiculos")
        if (sppoCodigos.isNotEmpty()) {
            b.addQueryParameter("sppo", sppoCodigos.joinToString(","))
        }
        when {
            brtTodos -> b.addQueryParameter("brt", "all")
            brtCodigos.isNotEmpty() -> b.addQueryParameter("brt", brtCodigos.joinToString(","))
        }
        if (detroLinhas.isNotEmpty()) {
            b.addQueryParameter(
                "detro",
                detroLinhas.joinToString(";") {
                    "${it.idEmpresa}:${it.idInterno}:${it.codigoComercial}"
                }
            )
        }
        return WorkerParser.parse(client.getStringCapped(b.build().toString(), forceNetwork = true))
    }

    /**
     * O DETRO não tem caminho direto: a integração é privada e só existe atrás do
     * servidor da build privada. Aqui fica só o contrato, sem ônibus.
     */
    override suspend fun buscarDetro(linha: LinhaDetro): List<Veiculo> = emptyList()

    /**
     * Ônibus da Prefeitura direto da API ITS, só quando o Worker está fora. A `/gps/sppo`
     * é desligada até 30/11/2026; a ITS é a substituta oficial. Uma chamada por linha e
     * por minuto (corrente e anterior), até [MAX_LINHAS_ITS] linhas, no máximo a cada
     * [INTERVALO_ITS_MS]: cada chamada pesa de 15 a 73 KB sem gzip (04/11), e cada
     * aparelho sai pelo próprio IP. Por isso não serve como caminho normal.
     *
     * [janelaSegundos] ficou da `/gps/sppo`; a ITS trabalha por minuto.
     */
    override suspend fun buscarSppo(
        linhas: Set<String>,
        janelaSegundos: Long
    ): List<Veiculo> = buscarSppoDetalhado(linhas, janelaSegundos).veiculos

    override suspend fun buscarSppoDetalhado(
        linhas: Set<String>,
        janelaSegundos: Long
    ): ResultadoSppoDireto = withContext(Dispatchers.IO) {
        val todas = linhas.map { it.trim().uppercase(Locale.ROOT) }.filter(String::isNotEmpty)
            .distinct().sorted()
        if (todas.isEmpty()) return@withContext ResultadoSppoDireto(emptyList(), emptySet(), false)
        val chave = "onibus:" + todas.joinToString(",")
        memoizadoSppo(chave) { agora ->
            val pedidas = selecionarLoteSppo(todas)
            val porLinha = coroutineScope {
                pedidas.map { linha ->
                    async {
                        val corpos = minutosIts(agora).map { minuto ->
                            async {
                                semaforoIts.withPermit {
                                    lerIts(urlIts(minuto, modo = "onibus", servico = linha))
                                }
                            }
                        }.awaitAll().filterNotNull()
                        val veiculosLinha = if (corpos.isEmpty()) {
                            null
                        } else {
                            SppoParser.parseItsVeiculos(corpos, setOf(linha), agora)
                        }
                        linha to veiculosLinha
                    }
                }.awaitAll()
            }
            val atendidas = porLinha.mapNotNull { (linha, lista) -> if (lista != null) linha else null }.toSet()
            if (atendidas.isEmpty()) throw IOException("ITS fora do ar")
            val veiculos = porLinha.flatMap { it.second.orEmpty() }
            val coberturaParcial = pedidas.size < todas.size || atendidas.size < pedidas.size
            ResultadoSppoDireto(
                veiculos = veiculos,
                linhasAtendidas = atendidas,
                coberturaParcial = coberturaParcial
            )
        }
    }

    /**
     * BRT direto da API ITS (`modo=brt`), só quando o Worker está fora. Com linha, uma
     * chamada por minuto; sem linha, a frota inteira de um minuto, ~1 MB (07/11): por
     * isso o intervalo mínimo vale também aqui.
     */
    override suspend fun buscarBrt(linhaFiltro: String?): List<Veiculo> =
        withContext(Dispatchers.IO) {
            val linha = linhaFiltro?.trim()?.uppercase(Locale.ROOT)?.takeIf(String::isNotEmpty)
            memoizado("brt:" + (linha ?: "*")) { agora ->
                val corpos = if (linha != null) {
                    coroutineScope {
                        minutosIts(agora).map { minuto ->
                            async {
                                semaforoIts.withPermit {
                                    lerIts(urlIts(minuto, modo = "brt", servico = linha))
                                }
                            }
                        }.awaitAll()
                    }
                } else {
                    listOf(
                        semaforoIts.withPermit {
                            lerIts(urlIts(minutosIts(agora).first(), modo = "brt", servico = null))
                        }
                    )
                }
                BrtParser.parseItsVeiculos(corpos.filterNotNull(), setOfNotNull(linha), agora)
                    ?: throw IOException("ITS fora do ar")
            }
        }

    private val semaforoIts = Semaphore(MAX_CONCORRENCIA_ITS)
    private var cursorRotacaoSppo = 0
    private val memoria = HashMap<String, Pair<Long, List<Veiculo>>>()
    private val memoriaSppo = HashMap<String, Pair<Long, ResultadoSppoDireto>>()
    private val travaMemoria = Mutex()

    /** Revezamento entre excedentes para nenhuma linha ficar eternamente sem consulta direta. */
    private suspend fun selecionarLoteSppo(todas: List<String>): List<String> {
        if (todas.size <= MAX_LINHAS_ITS) return todas
        return travaMemoria.withLock {
            val inicio = cursorRotacaoSppo % todas.size
            cursorRotacaoSppo = (inicio + MAX_LINHAS_ITS) % todas.size
            List(MAX_LINHAS_ITS) { i -> todas[(inicio + i) % todas.size] }
        }
    }

    /** Mesma consulta dentro de [INTERVALO_ITS_MS] devolve a resposta anterior, sem rede. */
    private suspend fun memoizado(chave: String, buscar: suspend (agora: Long) -> List<Veiculo>): List<Veiculo> {
        val agora = relogio()
        travaMemoria.withLock {
            memoria[chave]?.let { (em, veiculos) -> if (agora - em in 0 until INTERVALO_ITS_MS) return veiculos }
        }
        val veiculos = buscar(agora)
        travaMemoria.withLock {
            memoria.entries.removeAll { (_, valor) -> agora - valor.first >= INTERVALO_ITS_MS }
            memoria[chave] = agora to veiculos
        }
        return veiculos
    }

    private suspend fun memoizadoSppo(
        chave: String,
        buscar: suspend (agora: Long) -> ResultadoSppoDireto
    ): ResultadoSppoDireto {
        val agora = relogio()
        travaMemoria.withLock {
            memoriaSppo[chave]?.let { (em, res) -> if (agora - em in 0 until INTERVALO_ITS_MS) return res }
        }
        val resultado = buscar(agora)
        travaMemoria.withLock {
            memoriaSppo.entries.removeAll { (_, valor) -> agora - valor.first >= INTERVALO_ITS_MS }
            memoriaSppo[chave] = agora to resultado
        }
        return resultado
    }

    /** Uma chamada que falha não derruba a outra do mesmo minuto: null e segue. */
    private fun lerIts(url: String): String? = try {
        client.getStringCapped(url, forceNetwork = true)
    } catch (e: IOException) {
        null
    }

    private fun urlIts(minutoMs: Long, modo: String, servico: String?): String {
        val b = BuildConfig.ITS_URL.toHttpUrl().newBuilder()
            .addQueryParameter("minuto_utc", minutoUtc(minutoMs))
            .addQueryParameter("modo", modo)
            .addQueryParameter("limit", "5000")
        if (servico != null) b.addQueryParameter("servico", servico)
        return b.build().toString()
    }

    companion object {
        /** Plano da migração (etapa 5). */
        const val MAX_LINHAS_ITS = 6
        const val MAX_CONCORRENCIA_ITS = 4
        const val INTERVALO_ITS_MS = 30_000L

        /**
         * Nos segundos 0 a 19 a ITS ainda não tem o minuto corrente (medido em 04/11):
         * antes disso, o anterior e o de 2 min atrás. Mesma regra do Worker.
         */
        internal fun minutosIts(agoraMs: Long): List<Long> {
            val minuto = agoraMs / 60_000 * 60_000
            val segundo = (agoraMs - minuto) / 1_000
            return if (segundo >= 20) listOf(minuto, minuto - 60_000) else listOf(minuto - 60_000, minuto - 120_000)
        }

        internal fun minutoUtc(minutoMs: Long): String =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:00'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date(minutoMs))
    }
}

internal fun combinarStatusFonte(atual: StatusFonte, outro: StatusFonte): StatusFonte {
    val estadoCombinado = if (atual.estado.prioridade >= outro.estado.prioridade) {
        atual.estado
    } else {
        outro.estado
    }
    return StatusFonte(
        estado = estadoCombinado,
        observadoEmMs = listOfNotNull(atual.observadoEmMs, outro.observadoEmMs).minOrNull(),
        veiculos = atual.veiculos + outro.veiculos,
        dadosEmMs = listOfNotNull(atual.dadosEmMs, outro.dadosEmMs).maxOrNull(),
        semHorarioGps = atual.semHorarioGps || outro.semHorarioGps
    )
}

private val EstadoFonte.prioridade: Int
    get() = when (this) {
        EstadoFonte.FRESH -> 0
        EstadoFonte.EMPTY -> 1
        EstadoFonte.STALE -> 2
        EstadoFonte.ERROR -> 3
    }
