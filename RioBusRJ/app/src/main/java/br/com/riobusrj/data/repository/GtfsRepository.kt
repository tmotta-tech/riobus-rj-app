package br.com.riobusrj.data.repository

import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import br.com.riobusrj.data.source.IndiceParadas
import android.content.Context
import androidx.core.util.AtomicFile
import br.com.riobusrj.BuildConfig
import br.com.riobusrj.data.local.GtfsSyncStore
import br.com.riobusrj.data.network.HttpClientFactory
import br.com.riobusrj.data.network.HttpStatusException
import br.com.riobusrj.data.source.GtfsArchiveParser
import br.com.riobusrj.data.source.GtfsDateUtil
import br.com.riobusrj.data.source.GtfsHttpDateUtil
import br.com.riobusrj.data.source.GtfsServiceCalendar
import br.com.riobusrj.data.source.GtfsLimits
import br.com.riobusrj.data.source.calendarioGtfsVencido
import br.com.riobusrj.data.source.fimDeValidadePresumido
import br.com.riobusrj.data.source.programacaoGtfsVencidaEm
import br.com.riobusrj.data.source.servicoGtfsAtivo
import br.com.riobusrj.data.model.FaixaHorarioGtfs
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStreamWriter
import java.util.UUID
import kotlin.math.round

/**
 * GTFS estático do Rio (data.rio / SMTR) — dá NOME e TRAÇADO às linhas.
 *
 * O zip oficial tem ~25 MB (item ArcGIS da Prefeitura), mensal. O download vai
 * para um arquivo temporário, sem ocupar a memória, e dele extraímos:
 *  - routes.txt  → índice código→nome (poucos KB);
 *  - trips.txt   → mapa route_id→shape_id (moderado);
 *  - shapes.txt  → traçado de cada shape (GRANDE — lido em duas passagens e
 *    reduzido antes de permanecer em memória).
 *
 * Resultado persistido em arquivos compactos: nomes, traçados, paradas e
 * faixas de operação por código.
 * Tudo é best-effort: falha em shapes não impede os nomes, e falha geral
 * mantém o índice anterior.
 */
class GtfsRepository(
    private val context: Context,
    client: OkHttpClient,
    private val syncStore: GtfsSyncStore = GtfsSyncStore(context),
    // Relógio injetável: os testes controlam o tempo sem esperar de verdade.
    private val agoraMs: () -> Long = System::currentTimeMillis
) : GtfsRepo {

    // O zip tem ~25 MB: o callTimeout de 30 s do cliente padrão abortava o
    // download antes do fim em qualquer rede que não fosse muito rápida.
    private val client: OkHttpClient = HttpClientFactory.paraDownloadGrande(client)

    private val generationsDir: File get() = File(context.filesDir, GENERATIONS_DIR)

    companion object {
        private const val MAX_TRACADOS_EM_CACHE = 12
        private const val MAX_PARADAS_EM_CACHE = 24
        private const val MAX_FREQUENCIAS_EM_CACHE = 24
        private const val MAX_CONSULTAS_PERTO_EM_CACHE = 4
        private const val GRADE_PERTO_GRAUS = 0.0003
        private const val MAX_ZIP_STREAM_BYTES = 120L * 1024 * 1024
        private const val MANIFEST_NAME = "gtfs_manifest"
        private const val MANIFEST_BACKUP_NAME = "gtfs_manifest.bak"
        private const val MANIFEST_NEW_NAME = "gtfs_manifest.new"
        private const val GENERATIONS_DIR = "gtfs_generations"
        private val ID_GERAÇÃO = Regex("[A-Za-z0-9_-]{1,80}")
        private const val ARQUIVO_ROUTE_IDS = "gtfs_route_ids.tsv"
        /** Novo depois da 2.2.0. Geração sem ele foi feita por versão antiga: baixa o GTFS de novo uma vez. */
        internal const val ARQUIVO_SHAPES_SENTIDO = "gtfs_shapes_sentido.tsv"
        /** Novo depois da 2.2.3; vazio quando o feed não declara até quando vale. */
        private const val ARQUIVO_VALIDADE = "gtfs_validade.tsv"
        /** Fora da geração: a tabela vem do Worker, não do zip, e sobrevive à troca de GTFS. */
        private const val ARQUIVO_SERVICOS_SPPO = "sppo_servicos.tsv"
        private val PERSISTENCE_LOCK = Any()
        internal fun aplicarArquivo(
            arquivo: File,
            diretorio: File,
            limits: GtfsLimits = GtfsLimits(),
            antesDeGravarShapes: () -> Unit = {}
        ): Map<String, String> {
            val resultado = GtfsArchiveParser.parse(arquivo, limits)
            return synchronized(PERSISTENCE_LOCK) {
                val gerações = File(diretorio, GENERATIONS_DIR)
                if (!gerações.exists() && !gerações.mkdirs()) {
                    throw IOException("Não foi possível criar diretório de gerações GTFS")
                }
                val id = UUID.randomUUID().toString()
                val staging = File(gerações, ".staging-$id")
                val final = File(gerações, id)
                if (!staging.mkdirs()) throw IOException("Não foi possível criar staging GTFS")
                try {
                    gravarIndice(File(staging, "gtfs_rotas.tsv"), resultado.indice)
                    gravarIndice(File(staging, ARQUIVO_ROUTE_IDS), resultado.codigoPorRouteId)
                    antesDeGravarShapes()
                    // Mesmo sem geometria, o arquivo é publicado vazio para não herdar a geração anterior.
                    gravarShapes(File(staging, "gtfs_shapes.tsv"), resultado.tracados)
                    gravarShapesPorSentido(File(staging, ARQUIVO_SHAPES_SENTIDO), resultado.tracadosPorSentido)
                    gravarParadas(File(staging, "gtfs_stops.tsv"), resultado.paradas)
                    gravarFrequencias(
                        File(staging, "gtfs_frequencies.tsv"),
                        resultado.frequenciasPorServico,
                        resultado.frequencias
                    )
                    gravarCalendarios(
                        File(staging, "gtfs_calendar.tsv"),
                        File(staging, "gtfs_calendar_dates.tsv"),
                        resultado.calendarios,
                        resultado.excecoesCalendario
                    )
                    gravarAtomico(File(staging, ARQUIVO_VALIDADE)) { w ->
                        resultado.fimDeValidade?.let { w.appendLine(it.toString()) }
                    }
                    if (!staging.renameTo(final)) throw IOException("Não foi possível finalizar geração GTFS")
                    publicarManifesto(diretorio, id)
                    limparGeraçõesAntigas(gerações, id)
                } catch (erro: Exception) {
                    staging.deleteRecursively()
                    final.deleteRecursively()
                    throw erro
                }
                resultado.indice
            }
        }

        private fun publicarManifesto(diretorio: File, id: String) {
            val manifesto = File(diretorio, MANIFEST_NAME)
            val backup = File(diretorio, MANIFEST_BACKUP_NAME)
            val novo = File(diretorio, MANIFEST_NEW_NAME)
            val anterior = recuperarManifesto(diretorio)
            if (anterior == backup && backup.exists() && !manifesto.exists()) {
                throw IOException("Não foi possível recuperar manifesto GTFS anterior")
            }
            try {
                FileOutputStream(novo).use { output ->
                    output.write(id.toByteArray(Charsets.UTF_8))
                    output.fd.sync()
                }
                if (backup.exists() && !backup.delete()) {
                    throw IOException("Não foi possível remover backup antigo do manifesto GTFS")
                }
                if (manifesto.exists() && !manifesto.renameTo(backup)) {
                    throw IOException("Não foi possível preservar manifesto GTFS anterior")
                }
                if (!novo.renameTo(manifesto)) {
                    if (!manifesto.exists() && backup.exists()) backup.renameTo(manifesto)
                    throw IOException("Não foi possível publicar manifesto GTFS")
                }
                backup.delete()
            } catch (erro: Exception) {
                novo.delete()
                if (!manifesto.exists() && backup.exists()) backup.renameTo(manifesto)
                throw erro
            }
        }

        private fun recuperarManifesto(diretorio: File): File {
            val manifesto = File(diretorio, MANIFEST_NAME)
            val backup = File(diretorio, MANIFEST_BACKUP_NAME)
            if (!manifesto.exists() && backup.exists()) backup.renameTo(manifesto)
            if (manifesto.exists() && backup.exists()) backup.delete()
            return manifesto.takeIf { it.exists() } ?: backup
        }

        private fun limparGeraçõesAntigas(gerações: File, atual: String) {
            runCatching {
                gerações.listFiles().orEmpty()
                    .filter { it.name != atual }
                    .forEach { it.deleteRecursively() }
            }
        }

        private fun gravarIndice(destino: File, indice: Map<String, String>) {
            gravarAtomico(destino) { w ->
                for ((cod, nome) in indice) {
                    w.appendLine("${sanitizar(cod)}\t${sanitizar(nome)}")
                }
            }
        }

        private fun gravarShapes(destino: File, tracados: Map<String, List<Pair<Double, Double>>>) {
            gravarAtomico(destino) { w ->
                for ((cod, pts) in tracados) {
                    val enc = pts.joinToString(";") {
                        "%.5f,%.5f".format(java.util.Locale.US, it.first, it.second)
                    }
                    w.appendLine("${sanitizar(cod)}\t$enc")
                }
            }
        }

        /** Uma linha por sentido: `CODIGO\tdirection_id\tpontos`. */
        private fun gravarShapesPorSentido(
            destino: File,
            tracados: Map<String, Map<Int, List<Pair<Double, Double>>>>
        ) {
            gravarAtomico(destino) { w ->
                for ((cod, porSentido) in tracados) {
                    for ((direcao, pts) in porSentido) {
                        val enc = pts.joinToString(";") {
                            "%.5f,%.5f".format(java.util.Locale.US, it.first, it.second)
                        }
                        w.appendLine("${sanitizar(cod)}\t$direcao\t$enc")
                    }
                }
            }
        }

        private fun gravarParadas(destino: File, paradas: Map<String, List<ParadaLinhaGtfs>>) {
            gravarAtomico(destino) { w ->
                for ((codigo, itens) in paradas) {
                    for (parada in itens) {
                        w.appendLine(
                            listOf(
                                sanitizar(codigo),
                                parada.direcaoId?.toString().orEmpty(),
                                sanitizar(parada.destino),
                                parada.sequencia.toString(),
                                sanitizar(parada.stopId),
                                sanitizar(parada.nome),
                                parada.latitude.toString(),
                                parada.longitude.toString(),
                                parada.horarioBaseSegundos?.toString().orEmpty()
                            ).joinToString("\t")
                        )
                    }
                }
            }
        }

        private fun gravarFrequencias(
            destino: File,
            frequenciasPorServico: Map<String, List<br.com.riobusrj.data.source.FrequenciaGtfsPersistida>>,
            frequenciasAtivas: Map<String, List<FaixaHorarioGtfs>>
        ) {
            gravarAtomico(destino) { w ->
                if (frequenciasPorServico.isNotEmpty()) {
                    for ((codigo, itens) in frequenciasPorServico) {
                        for (item in itens) {
                            if (item.serviceId.isNotBlank()) {
                                gravarFrequencia(w, codigo, item.serviceId, item.faixa)
                            }
                        }
                    }
                } else {
                    for ((codigo, itens) in frequenciasAtivas) {
                        for (faixa in itens) {
                            gravarFrequencia(w, codigo, "", faixa)
                        }
                    }
                }
            }
        }

        private fun gravarFrequencia(
            w: BufferedWriter,
            codigo: String,
            serviceId: String,
            faixa: FaixaHorarioGtfs
        ) {
            w.appendLine(
                listOf(
                    sanitizar(codigo),
                    faixa.direcaoId?.toString().orEmpty(),
                    sanitizar(faixa.destino),
                    faixa.inicioSegundos.toString(),
                    faixa.fimSegundos.toString(),
                    faixa.intervaloSegundos.toString(),
                    sanitizar(serviceId)
                ).joinToString("\t")
            )
        }

        private fun gravarCalendarios(
            calendario: File,
            datas: File,
            servicos: Map<String, GtfsServiceCalendar>,
            excecoes: Map<String, Map<Int, Int>>
        ) {
            gravarAtomico(calendario) { w ->
                for ((_, service) in servicos) {
                    w.appendLine(
                        listOf(
                            sanitizar(service.serviceId),
                            if (0 in service.diasSemana) "1" else "0",
                            if (1 in service.diasSemana) "1" else "0",
                            if (2 in service.diasSemana) "1" else "0",
                            if (3 in service.diasSemana) "1" else "0",
                            if (4 in service.diasSemana) "1" else "0",
                            if (5 in service.diasSemana) "1" else "0",
                            if (6 in service.diasSemana) "1" else "0",
                            service.inicioData.toString(),
                            service.fimData.toString()
                        ).joinToString("\t")
                    )
                }
            }
            gravarAtomico(datas) { w ->
                for ((serviceId, porData) in excecoes) {
                    for ((data, tipo) in porData) {
                        w.appendLine(
                            listOf(
                                sanitizar(serviceId),
                                data.toString(),
                                tipo.toString()
                            ).joinToString("\t")
                        )
                    }
                }
            }
        }

        private fun sanitizar(valor: String): String =
            valor.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

        private inline fun gravarAtomico(destino: File, escrever: (BufferedWriter) -> Unit) {
            val arquivo = AtomicFile(destino)
            var stream: java.io.FileOutputStream? = null
            try {
                val output = arquivo.startWrite()
                stream = output
                val writer = OutputStreamWriter(output, Charsets.UTF_8).buffered()
                escrever(writer)
                writer.flush()
                arquivo.finishWrite(output)
                stream = null
            } catch (erro: Exception) {
                stream?.let { runCatching { arquivo.failWrite(it) } }
                throw erro
            }
        }
    }

    /** Índice do catálogo, já com as linhas renumeradas pelo número novo (ver [AliasesSppo]). */
    override suspend fun indiceLocal(): Map<String, String> = withContext(Dispatchers.IO) {
        AliasesSppo.aplicarNoIndice(indiceGtfs(), aliases(), lerServicosSppo().keys)
    }

    private fun indiceGtfs(): Map<String, String> {
        val f = arquivoDaGeração("gtfs_rotas.tsv")
        if (f == null || !f.exists()) return indiceBootstrap()
        return try {
            f.useLines { lerIndice(it) }
        } catch (_: Exception) {
            indiceBootstrap()
        }
    }

    /**
     * route_id → código. Gerações gravadas antes desta tabela existir usam a
     * cópia empacotada no app, tirada do mesmo GTFS de junho de 2026 — assim
     * ninguém precisa baixar 25 MB de novo só para ganhar os apelidos.
     */
    private fun codigoPorRouteId(): Map<String, String> {
        val f = arquivoDaGeração(ARQUIVO_ROUTE_IDS)
        if (f != null && f.exists()) {
            runCatching { f.useLines { lerIndice(it) } }.getOrNull()?.let { return it }
        }
        return try {
            context.assets.open("gtfs_route_ids_bootstrap.tsv").bufferedReader(Charsets.UTF_8).useLines { lerIndice(it) }
        } catch (_: IOException) {
            emptyMap()
        }
    }

    private val arquivoServicosSppo: File get() = File(context.filesDir, ARQUIVO_SERVICOS_SPPO)

    private fun lerServicosSppo(): Map<String, List<String>> = try {
        if (!arquivoServicosSppo.exists()) emptyMap() else arquivoServicosSppo.useLines { linhas ->
            linhas.mapNotNull { linha ->
                val partes = linha.split('\t', limit = 2)
                val rotas = partes.getOrNull(1)?.split(',')?.filter { it.isNotBlank() }.orEmpty()
                if (partes[0].isNotBlank() && rotas.isNotEmpty()) partes[0] to rotas else null
            }.toMap()
        }
    } catch (_: IOException) {
        emptyMap()
    }

    @Volatile private var aliasesEmCache: Pair<String, Map<String, String>>? = null

    /** Serviço → código GTFS, recalculado só quando muda a geração ou a tabela do Worker. */
    private fun aliases(): Map<String, String> {
        val arquivo = arquivoServicosSppo
        val chave = "${generationIdAtual()}|${arquivo.lastModified()}|${arquivo.length()}"
        aliasesEmCache?.takeIf { it.first == chave }?.let { return it.second }
        val servicos = lerServicosSppo()
        val calculados = if (servicos.isEmpty()) {
            emptyMap()
        } else {
            AliasesSppo.calcular(servicos, codigoPorRouteId(), indiceGtfs().keys)
        }
        aliasesEmCache = chave to calculados
        return calculados
    }

    /** Código como está nos arquivos do GTFS: o 685 é lido como LECD140. */
    private fun codigoGtfs(codigo: String): String {
        val alvo = codigo.trim().uppercase()
        return aliases()[alvo] ?: alvo
    }

    override suspend fun salvarServicosSppo(servicos: Map<String, List<String>>): Boolean =
        withContext(Dispatchers.IO) {
            synchronized(PERSISTENCE_LOCK) {
                // Soma à tabela anterior: uma consulta de madrugada vê só as
                // linhas noturnas, e não deve apagar o apelido das diurnas.
                val anteriores = lerServicosSppo()
                val novos = (anteriores + servicos).toSortedMap()
                gravarAtomico(arquivoServicosSppo) { w ->
                    novos.forEach { (servico, rotas) ->
                        w.appendLine("${sanitizar(servico)}\t${rotas.joinToString(",") { sanitizar(it) }}")
                    }
                }
                anteriores != novos
            }
        }

    override suspend fun servicosSppoAtualizadoEm(): Long? = withContext(Dispatchers.IO) {
        arquivoServicosSppo.takeIf { it.exists() }?.lastModified()?.takeIf { it > 0L }
    }

    private fun indiceBootstrap(): Map<String, String> = try {
        context.assets.open("gtfs_bootstrap.tsv").bufferedReader(Charsets.UTF_8).useLines { lerIndice(it) }
    } catch (_: IOException) {
        emptyMap()
    }

    private fun lerIndice(linhas: Sequence<String>): Map<String, String> = linhas.mapNotNull { linha ->
        val partes = linha.split('\t', limit = 2)
        if (partes.size == 2 && partes[0].isNotBlank()) partes[0] to partes[1] else null
    }.toMap()

    /**
     * Idade do CONTEÚDO (Last-Modified enviado pelo Worker), não da data em
     * que o app baixou o arquivo — um feed aprovado há 45 dias continua tendo
     * 45 dias de idade mesmo baixado agora mesmo. `null` enquanto a data de
     * conteúdo não é conhecida (antes da primeira checagem condicional bem-
     * sucedida, ou geração migrada de uma instalação anterior ao Worker).
     */
    override suspend fun idadeDias(): Long? = withContext(Dispatchers.IO) {
        GtfsSyncPolicy.idadeConteudoDias(estadoSincronizacaoAtual().contentDateMs, agoraMs())
    }

    /**
     * Sem tocar rede: decide se a próxima chamada de [verificarEAtualizar]
     * vale a pena agora, pela cadência (instante da última checagem bem-
     * sucedida) e não pela idade do conteúdo: confundir os dois causaria download de 25 MB toda
     * vez que o app abre em Wi-Fi enquanto a Prefeitura não publica um feed
     * novo.
     */
    override suspend fun deveVerificar(maxAgeDias: Long): Boolean = withContext(Dispatchers.IO) {
        val estado = estadoSincronizacaoAtual()
        GtfsSyncPolicy.deveVerificar(
            checkedAtMs = estado.checkedAtMs,
            agoraMs = agoraMs(),
            maxAgeDias = maxAgeDias,
            // Geração antiga sem traçado por sentido conta como vencida: no máximo um dia de espera.
            calendarioVencido = calendarioVencido() || geracaoSemTracadoPorSentido(),
            proximaTentativaPermitidaMs = estado.proximaTentativaPermitidaMs
        )
    }

    /** Há GTFS local, mas gravado por uma versão que não montava o traçado por sentido. */
    private fun geracaoSemTracadoPorSentido(): Boolean {
        if (arquivoDaGeração("gtfs_shapes.tsv")?.exists() != true) return false
        return arquivoDaGeração(ARQUIVO_SHAPES_SENTIDO)?.exists() != true
    }

    /** Estado de sincronização salvo, descartado se descrever uma geração diferente da ativa. */
    private suspend fun estadoSincronizacaoAtual(): GtfsSyncState =
        GtfsSyncPolicy.estadoParaGeracao(generationIdAtual(), syncStore.ler())

    private fun generationIdAtual(): String? = synchronized(PERSISTENCE_LOCK) {
        recuperarManifesto(context.filesDir).takeIf { it.exists() }
            ?.let { runCatching { it.readText(Charsets.UTF_8).trim() }.getOrNull() }
    }

    /*
     * Leituras recentes por arquivo e linha. Cada consulta varria o TSV inteiro
     * (shapes e stops têm megabytes) a cada troca de filtro, seleção ou
     * abertura do seletor. A chave inclui caminho e data do arquivo: uma
     * geração nova do GTFS mora em outro diretório e nunca reaproveita entrada.
     */
    private val cacheTracados = CacheLeituras<List<Pair<Double, Double>>>(MAX_TRACADOS_EM_CACHE)
    private val cacheTracadosSentido = CacheLeituras<Map<Int, List<Pair<Double, Double>>>>(MAX_TRACADOS_EM_CACHE)
    private val cacheParadas = CacheLeituras<List<ParadaLinhaGtfs>>(MAX_PARADAS_EM_CACHE)
    private val cacheFrequencias = CacheLeituras<List<FaixaHorarioGtfs>>(MAX_FREQUENCIAS_EM_CACHE)
    private val cachePerto = CacheLeituras<List<String>>(MAX_CONSULTAS_PERTO_EM_CACHE)

    private fun chaveDeLeitura(f: File, vararg partes: Any): String =
        "${f.path}|${f.lastModified()}|${partes.joinToString("|")}"

    override suspend fun tracadoDaRota(codigo: String): List<Pair<Double, Double>> =
        withContext(Dispatchers.IO) {
            val f = arquivoDaGeração("gtfs_shapes.tsv") ?: return@withContext emptyList()
            if (!f.exists()) return@withContext emptyList()
            val alvo = codigoGtfs(codigo)
            val chave = chaveDeLeitura(f, alvo)
            cacheTracados[chave]?.let { return@withContext it }
            try {
                f.useLines { seq ->
                    seq.firstOrNull { it.substringBefore('\t').uppercase() == alvo }
                        ?.substringAfter('\t')
                        ?.let(::lerPontos) ?: emptyList()
                }.also { if (it.isNotEmpty()) cacheTracados[chave] = it }
            } catch (_: Exception) {
                emptyList()
            }
        }

    override suspend fun tracadosPorSentido(codigo: String): Map<Int, List<Pair<Double, Double>>> =
        withContext(Dispatchers.IO) {
            val f = arquivoDaGeração(ARQUIVO_SHAPES_SENTIDO)?.takeIf { it.exists() } ?: return@withContext emptyMap()
            val alvo = codigoGtfs(codigo)
            val chave = chaveDeLeitura(f, alvo)
            cacheTracadosSentido[chave]?.let { return@withContext it }
            try {
                val saida = HashMap<Int, List<Pair<Double, Double>>>()
                f.useLines { seq ->
                    seq.filter { it.substringBefore('\t').uppercase() == alvo }.forEach { linha ->
                        val campos = linha.split('\t', limit = 3)
                        val direcao = campos.getOrNull(1)?.toIntOrNull() ?: return@forEach
                        val pontos = campos.getOrNull(2)?.let(::lerPontos).orEmpty()
                        if (pontos.size >= 2) saida[direcao] = pontos
                    }
                }
                saida.also { if (it.isNotEmpty()) cacheTracadosSentido[chave] = it }
            } catch (_: Exception) {
                emptyMap()
            }
        }

    private fun lerPontos(texto: String): List<Pair<Double, Double>> =
        texto.split(';').mapNotNull { par ->
            val c = par.split(',')
            val la = c.getOrNull(0)?.toDoubleOrNull()
            val lo = c.getOrNull(1)?.toDoubleOrNull()
            if (la != null && lo != null) la to lo else null
        }

    override suspend fun paradasDaRota(codigo: String): List<ParadaLinhaGtfs> =
        withContext(Dispatchers.IO) {
            val f = arquivoDaGeração("gtfs_stops.tsv") ?: return@withContext emptyList()
            val alvo = codigoGtfs(codigo)
            val chave = chaveDeLeitura(f, alvo)
            cacheParadas[chave]?.let { return@withContext it }
            lerLinhasDaRota(f, alvo, 9..9) { p ->
                val sequencia = p[3].toIntOrNull() ?: return@lerLinhasDaRota null
                val latitude = p[6].toDoubleOrNull() ?: return@lerLinhasDaRota null
                val longitude = p[7].toDoubleOrNull() ?: return@lerLinhasDaRota null
                ParadaLinhaGtfs(
                    stopId = p[4],
                    nome = p[5],
                    latitude = latitude,
                    longitude = longitude,
                    sequencia = sequencia,
                    direcaoId = p[1].toIntOrNull(),
                    destino = p[2],
                    horarioBaseSegundos = p[8].toIntOrNull()
                )
            }.orEmpty().also { if (it.isNotEmpty()) cacheParadas[chave] = it }
        }

    /**
     * Uma passada pelo arquivo de paradas guardando, por linha, a parada mais
     * próxima. A caixa em graus corta o cálculo de distância das paradas longe.
     */
    override suspend fun linhasPerto(
        latitude: Double,
        longitude: Double,
        raioMetros: Double
    ): List<String> = withContext(Dispatchers.IO) {
        val f = arquivoDaGeração("gtfs_stops.tsv")?.takeIf { it.exists() } ?: return@withContext emptyList()
        val chave = chaveDeLeitura(
            f, round(latitude / GRADE_PERTO_GRAUS), round(longitude / GRADE_PERTO_GRAUS), raioMetros
        )
        cachePerto[chave]?.let { return@withContext comNumeroDoCatalogo(it) }
        val margemLat = raioMetros / 111_000.0
        val margemLon = margemLat / kotlin.math.cos(Math.toRadians(latitude)).coerceAtLeast(.1)
        val melhor = HashMap<String, Double>()
        try {
            f.useLines { linhas ->
                linhas.forEach { linha ->
                    val p = linha.split('	')
                    if (p.size != 9) return@forEach
                    val lat = p[6].toDoubleOrNull() ?: return@forEach
                    val lon = p[7].toDoubleOrNull() ?: return@forEach
                    if (kotlin.math.abs(lat - latitude) > margemLat || kotlin.math.abs(lon - longitude) > margemLon) {
                        return@forEach
                    }
                    val d = br.com.riobusrj.util.GeoUtils.distanciaMetros(latitude, longitude, lat, lon)
                    if (d <= raioMetros) {
                        val codigo = p[0].uppercase()
                        if (d < (melhor[codigo] ?: Double.MAX_VALUE)) melhor[codigo] = d
                    }
                }
            }
        } catch (_: IOException) {
            return@withContext emptyList()
        }
        comNumeroDoCatalogo(melhor.entries.sortedBy { it.value }.map { it.key }.also { cachePerto[chave] = it })
    }

    /** Um índice por geração do GTFS: a chave muda quando o arquivo muda. */
    @Volatile private var indiceParadasEmCache: Pair<String, IndiceParadas>? = null
    private val montandoIndiceParadas = Mutex()

    override suspend fun indiceParadas(): IndiceParadas? = withContext(Dispatchers.IO) {
        val f = arquivoDaGeração("gtfs_stops.tsv")?.takeIf { it.exists() } ?: return@withContext null
        val chave = chaveDeLeitura(f)
        indiceParadasEmCache?.takeIf { it.first == chave }?.let { return@withContext it.second }
        // Duas telas pedindo ao mesmo tempo leem o arquivo uma vez só.
        montandoIndiceParadas.withLock {
            indiceParadasEmCache?.takeIf { it.first == chave }?.let { return@withLock it.second }
            try {
                f.useLines { IndiceParadas.ler(it) }.also { indiceParadasEmCache = chave to it }
            } catch (_: IOException) {
                null
            }
        }
    }

    /** Linha renumerada aparece pelo número que o catálogo mostra. Fora do cache: os apelidos mudam. */
    private suspend fun comNumeroDoCatalogo(codigos: List<String>): List<String> {
        val indice = indiceLocal()
        val numeroNovo = aliases().entries.groupBy({ it.value }, { it.key })
        return codigos.map { codigo ->
            if (codigo in indice) codigo else numeroNovo[codigo]?.firstOrNull { it in indice } ?: codigo
        }.distinct()
    }

    override suspend fun frequenciasDaRota(codigo: String): List<FaixaHorarioGtfs> =
        withContext(Dispatchers.IO) {
            val f = arquivoDaGeração("gtfs_frequencies.tsv")?.takeIf { it.exists() } ?: return@withContext emptyList()
            val arquivoCalendario = f.resolveSibling("gtfs_calendar.tsv")
            val arquivoExcecoes = f.resolveSibling("gtfs_calendar_dates.tsv")
            val dataAtual = GtfsDateUtil.hoje(agoraMs())
            val alvo = codigoGtfs(codigo)
            val chave = chaveDeLeitura(f, dataAtual, alvo, arquivoCalendario.lastModified(), arquivoExcecoes.lastModified())
            cacheFrequencias[chave]?.let { return@withContext it }
            val calendarios = lerCalendarios(arquivoCalendario)
            val excecoes = lerExcecoes(arquivoExcecoes)
            val faixas = lerLinhasDaRota(f, alvo, 6..7) { p ->
                val inicio = p[3].toIntOrNull() ?: return@lerLinhasDaRota null
                val fim = p[4].toIntOrNull() ?: return@lerLinhasDaRota null
                val intervalo = p[5].toIntOrNull() ?: return@lerLinhasDaRota null
                val serviceId = p.getOrNull(6).orEmpty()
                if (p.size == 7 && !servicoGtfsAtivo(
                        serviceId = serviceId,
                        data = dataAtual,
                        calendarios = calendarios.orEmpty(),
                        excecoes = excecoes.orEmpty()
                    )
                ) return@lerLinhasDaRota null
                FaixaHorarioGtfs(p[1].toIntOrNull(), p[2], inicio, fim, intervalo)
            }
            if (faixas != null && calendarios != null && excecoes != null) {
                cacheFrequencias[chave] = faixas
            }
            faixas.orEmpty()
        }

    override suspend fun calendarioVencido(): Boolean = withContext(Dispatchers.IO) {
        calendarioGtfsVencido(
            calendarios = lerCalendarios(arquivoDaGeração("gtfs_calendar.tsv")).orEmpty(),
            excecoes = lerExcecoes(arquivoDaGeração("gtfs_calendar_dates.tsv")).orEmpty(),
            hoje = GtfsDateUtil.hoje()
        )
    }

    override suspend fun programacaoVencidaEm(): Int? = withContext(Dispatchers.IO) {
        programacaoGtfsVencidaEm(
            fimDeclarado = fimDeValidade(),
            calendarios = lerCalendarios(arquivoDaGeração("gtfs_calendar.tsv")).orEmpty(),
            excecoes = lerExcecoes(arquivoDaGeração("gtfs_calendar_dates.tsv")).orEmpty(),
            hoje = GtfsDateUtil.hoje(agoraMs())
        )
    }

    private suspend fun fimDeValidade(): Int? {
        val arquivo = arquivoDaGeração(ARQUIVO_VALIDADE)?.takeIf { it.exists() }
            ?: return fimDeValidadePresumido(estadoSincronizacaoAtual().contentDateMs)
        return try {
            GtfsDateUtil.parse(arquivo.readText(Charsets.UTF_8))
        } catch (_: IOException) {
            null
        }
    }

    private fun lerCalendarios(arquivo: File?): Map<String, GtfsServiceCalendar>? {
        if (arquivo == null || !arquivo.exists()) return emptyMap()
        return try {
            arquivo.useLines { linhas ->
                linhas.mapNotNull { linha ->
                    val p = linha.split('\t')
                    if (p.size != 10) return@mapNotNull null
                    val inicio = p[8].toIntOrNull() ?: return@mapNotNull null
                    val fim = p[9].toIntOrNull() ?: return@mapNotNull null
                    GtfsServiceCalendar(
                        serviceId = p[0],
                        inicioData = inicio,
                        fimData = fim,
                        diasSemana = p.subList(1, 8).mapIndexedNotNull { index, valor ->
                            if (valor == "1") index else null
                        }.toSet()
                    )
                }.associateBy { it.serviceId }
            }
        } catch (_: IOException) {
            null
        }
    }

    private fun lerExcecoes(arquivo: File?): Map<String, Map<Int, Int>>? {
        if (arquivo == null || !arquivo.exists()) return emptyMap()
        return try {
            arquivo.useLines { linhas ->
                linhas.mapNotNull { linha ->
                    val p = linha.split('\t')
                    if (p.size != 3 || p[0].isBlank()) return@mapNotNull null
                    val data = p[1].toIntOrNull() ?: return@mapNotNull null
                    val tipo = p[2].toIntOrNull() ?: return@mapNotNull null
                    if (tipo !in 1..2) null else p[0] to (data to tipo)
                }.groupBy({ it.first }, { it.second }).mapValues { (_, valores) -> valores.toMap() }
            }
        } catch (_: IOException) {
            null
        }
    }

    private fun <T> lerLinhasDaRota(
        arquivo: File,
        codigo: String,
        colunas: IntRange,
        converter: (List<String>) -> T?
    ): List<T>? {
        if (!arquivo.exists()) return emptyList()
        val alvo = codigo.trim().uppercase()
        val prefixo = alvo + '\t'
        return try {
            arquivo.useLines { linhas ->
                linhas.mapNotNull { linha ->
                    // Descarta pela primeira coluna antes de quebrar a linha toda.
                    if (!linha.startsWith(prefixo, ignoreCase = true)) return@mapNotNull null
                    val partes = linha.split('\t')
                    if (partes.size in colunas && partes[0].uppercase() == alvo) converter(partes) else null
                }.toList()
            }
        } catch (_: IOException) {
            null
        }
    }

    /** Resolve sempre o mesmo manifesto para índice, idade e geometria. */
    private fun arquivoDaGeração(nome: String): File? {
        val id = synchronized(PERSISTENCE_LOCK) {
            val manifesto = recuperarManifesto(context.filesDir)
            if (!manifesto.exists()) return@synchronized null
            runCatching { manifesto.readText(Charsets.UTF_8).trim() }.getOrNull()
        }
        if (id == null) {
            // Migração: instalações antigas ainda não possuem manifesto.
            return File(context.filesDir, nome).takeIf { it.exists() }
        }
        if (!ID_GERAÇÃO.matches(id)) return null
        val raiz = generationsDir.canonicalFile
        val geração = File(raiz, id).canonicalFile
        if (geração.parentFile != raiz) return null
        return File(geração, nome)
    }

    /** Download incondicional (sem `If-None-Match`). Mantido para compatibilidade; o app usa [verificarEAtualizar]. */
    override suspend fun baixarAtualizar(): Map<String, String> = withContext(Dispatchers.IO) {
        val temporario = File.createTempFile("gtfs_", ".zip", context.cacheDir)
        try {
            baixarArquivo(temporario)
            aplicarArquivo(temporario, context.filesDir)
            indiceLocal()
        } finally {
            temporario.delete()
        }
    }

    /** Sem servidor configurado não há GTFS para baixar: vira falha de rede comum. */
    private fun pedidoGtfs(): Request.Builder {
        if (BuildConfig.GTFS_URL.isBlank()) throw IOException("Servidor do GTFS nao configurado")
        return Request.Builder().url(BuildConfig.GTFS_URL).get()
    }

    private fun baixarArquivo(destino: File) {
        val request = pedidoGtfs().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} ao baixar GTFS")
            val body = response.body ?: throw IOException("Resposta vazia")
            body.byteStream().use { input -> escreverComLimite(input, destino) }
        }
    }

    /**
     * Checagem condicional com o Worker: manda o ETag salvo (se houver) em
     * `If-None-Match`. Em 304 não lê corpo nenhum (o servidor normalmente nem
     * envia); em 200 grava o zip em [destino]; qualquer outro código vira
     * falha SEM consumir o corpo como GTFS.
     */
    override suspend fun verificarEAtualizar(): ResultadoVerificacaoGtfs = withContext(Dispatchers.IO) {
        val agora = agoraMs()
        val estado = estadoSincronizacaoAtual()
        val temporario = File.createTempFile("gtfs_", ".zip", context.cacheDir)
        try {
            // Sem o ETag o Worker manda o zip mesmo sem mudança, e a geração ganha o arquivo novo.
            val etag = estado.etag.takeUnless { geracaoSemTracadoPorSentido() }
            val resposta = verificarRemoto(etag, temporario)
            when (GtfsSyncPolicy.outcomeParaCodigo(resposta.codigo)) {
                GtfsCheckOutcome.NAO_MODIFICADO -> {
                    syncStore.salvar(
                        estado.copy(
                            etag = resposta.etag ?: estado.etag,
                            checkedAtMs = agora,
                            proximaTentativaPermitidaMs = null
                        )
                    )
                    ResultadoVerificacaoGtfs(indiceLocal(), modificado = false)
                }
                GtfsCheckOutcome.ATUALIZADO -> {
                    aplicarArquivo(temporario, context.filesDir)
                    syncStore.salvar(
                        GtfsSyncState(
                            generationId = generationIdAtual(),
                            etag = resposta.etag,
                            contentDateMs = GtfsHttpDateUtil.parseLastModified(resposta.lastModified),
                            checkedAtMs = agora,
                            proximaTentativaPermitidaMs = null
                        )
                    )
                    ResultadoVerificacaoGtfs(indiceLocal(), modificado = true)
                }
                GtfsCheckOutcome.FALHA -> throw HttpStatusException(resposta.codigo, resposta.retryAfter)
            }
        } catch (erro: CancellationException) {
            throw erro
        } catch (erro: HttpStatusException) {
            registrarFalhaComBackoff(agora, erro.retryAfterMillis)
            throw erro
        } catch (erro: Exception) {
            registrarFalhaComBackoff(agora, null)
            throw erro
        } finally {
            temporario.delete()
        }
    }

    private suspend fun registrarFalhaComBackoff(agora: Long, retryAfterMillis: Long?) {
        val espera = maxOf(GtfsSyncPolicy.FALHA_INTERVALO_MINIMO_MS, retryAfterMillis ?: 0L)
        syncStore.registrarFalha(agora + espera)
    }

    private data class RespostaVerificacao(
        val codigo: Int,
        val etag: String?,
        val lastModified: String?,
        val retryAfter: String?
    )

    private fun verificarRemoto(etagAtual: String?, destino: File): RespostaVerificacao {
        val builder = pedidoGtfs()
        if (!etagAtual.isNullOrBlank()) builder.header("If-None-Match", etagAtual)
        client.newCall(builder.build()).execute().use { response ->
            if (response.code == 200) {
                val body = response.body ?: throw IOException("Resposta vazia")
                body.byteStream().use { input -> escreverComLimite(input, destino) }
            }
            return RespostaVerificacao(
                codigo = response.code,
                etag = response.header("ETag") ?: etagAtual,
                lastModified = response.header("Last-Modified"),
                retryAfter = response.header("Retry-After")
            )
        }
    }

    private fun escreverComLimite(input: InputStream, destino: File) {
        destino.outputStream().buffered().use { output ->
            val buffer = ByteArray(32 * 1024)
            var total = 0L
            while (true) {
                val lidos = input.read(buffer)
                if (lidos < 0) break
                total += lidos
                if (total > MAX_ZIP_STREAM_BYTES) {
                    throw IOException("GTFS maior que o esperado")
                }
                output.write(buffer, 0, lidos)
            }
        }
    }
}

/** LRU pequeno e sincronizado (sem `android.util.LruCache`, para rodar nos testes de JVM). */
private class CacheLeituras<V>(private val maximo: Int) {
    private val entradas = object : LinkedHashMap<String, V>(maximo, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, V>?) = size > maximo
    }

    operator fun get(chave: String): V? = synchronized(entradas) { entradas[chave] }

    operator fun set(chave: String, valor: V) {
        synchronized(entradas) { entradas[chave] = valor }
    }
}
