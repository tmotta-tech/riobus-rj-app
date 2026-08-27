package br.com.riobusrj.data.repository

import android.content.Context
import androidx.core.util.AtomicFile
import br.com.riobusrj.BuildConfig
import br.com.riobusrj.data.network.HttpClientFactory
import br.com.riobusrj.data.source.GtfsArchiveParser
import br.com.riobusrj.data.source.GtfsLimits
import br.com.riobusrj.data.model.FaixaHorarioGtfs
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedWriter
import java.io.File
import java.io.IOException
import java.io.OutputStreamWriter
import java.util.UUID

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
    client: OkHttpClient
) : GtfsRepo {

    // O zip tem ~25 MB: o callTimeout de 30 s do cliente padrão abortava o
    // download antes do fim em qualquer rede que não fosse muito rápida.
    private val client: OkHttpClient = HttpClientFactory.paraDownloadGrande(client)

    private val manifestFile: File get() = File(context.filesDir, MANIFEST_NAME)
    private val generationsDir: File get() = File(context.filesDir, GENERATIONS_DIR)

    companion object {
        private const val MAX_ZIP_STREAM_BYTES = 120L * 1024 * 1024
        private const val MANIFEST_NAME = "gtfs_manifest"
        private const val GENERATIONS_DIR = "gtfs_generations"
        private val ID_GERAÇÃO = Regex("[A-Za-z0-9_-]{1,80}")
        private val PERSISTENCE_LOCK = Any()
        const val TAMANHO_APROX_MB = 25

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
                    antesDeGravarShapes()
                    // Mesmo sem geometria, o arquivo é publicado vazio para não herdar a geração anterior.
                    gravarShapes(File(staging, "gtfs_shapes.tsv"), resultado.tracados)
                    gravarParadas(File(staging, "gtfs_stops.tsv"), resultado.paradas)
                    gravarFrequencias(File(staging, "gtfs_frequencies.tsv"), resultado.frequencias)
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
            val manifesto = AtomicFile(File(diretorio, MANIFEST_NAME))
            var output: java.io.FileOutputStream? = null
            try {
                output = manifesto.startWrite()
                output.writer(Charsets.UTF_8).apply {
                    write(id)
                    flush()
                }
                manifesto.finishWrite(output)
                output = null
            } catch (erro: Exception) {
                output?.let(manifesto::failWrite)
                throw erro
            }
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
            frequencias: Map<String, List<FaixaHorarioGtfs>>
        ) {
            gravarAtomico(destino) { w ->
                for ((codigo, itens) in frequencias) {
                    for (faixa in itens) {
                        w.appendLine(
                            listOf(
                                sanitizar(codigo),
                                faixa.direcaoId?.toString().orEmpty(),
                                sanitizar(faixa.destino),
                                faixa.inicioSegundos.toString(),
                                faixa.fimSegundos.toString(),
                                faixa.intervaloSegundos.toString()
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
                stream?.let(arquivo::failWrite)
                throw erro
            }
        }
    }

    override suspend fun indiceLocal(): Map<String, String> = withContext(Dispatchers.IO) {
        val f = arquivoDaGeração("gtfs_rotas.tsv")
        if (f == null || !f.exists()) return@withContext indiceBootstrap()
        try {
            f.useLines { lerIndice(it) }
        } catch (_: Exception) {
            indiceBootstrap()
        }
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

    override suspend fun idadeDias(): Long? = withContext(Dispatchers.IO) {
        val f = arquivoDaGeração("gtfs_rotas.tsv") ?: return@withContext null
        if (!f.exists()) return@withContext null
        (System.currentTimeMillis() - f.lastModified()) / (24 * 60 * 60 * 1000)
    }

    override suspend fun tracadoDaRota(codigo: String): List<Pair<Double, Double>> =
        withContext(Dispatchers.IO) {
            val f = arquivoDaGeração("gtfs_shapes.tsv") ?: return@withContext emptyList()
            if (!f.exists()) return@withContext emptyList()
            val alvo = codigo.trim().uppercase()
            try {
                f.useLines { seq ->
                    seq.firstOrNull { it.substringBefore('\t').uppercase() == alvo }
                        ?.substringAfter('\t')
                        ?.split(';')
                        ?.mapNotNull { par ->
                            val c = par.split(',')
                            val la = c.getOrNull(0)?.toDoubleOrNull()
                            val lo = c.getOrNull(1)?.toDoubleOrNull()
                            if (la != null && lo != null) la to lo else null
                        } ?: emptyList()
                }
            } catch (_: Exception) {
                emptyList()
            }
        }

    override suspend fun paradasDaRota(codigo: String): List<ParadaLinhaGtfs> =
        withContext(Dispatchers.IO) {
            val f = arquivoDaGeração("gtfs_stops.tsv") ?: return@withContext emptyList()
            lerLinhasDaRota(f, codigo, 9) { p ->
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
            }
        }

    override suspend fun frequenciasDaRota(codigo: String): List<FaixaHorarioGtfs> =
        withContext(Dispatchers.IO) {
            val f = arquivoDaGeração("gtfs_frequencies.tsv") ?: return@withContext emptyList()
            lerLinhasDaRota(f, codigo, 6) { p ->
                val inicio = p[3].toIntOrNull() ?: return@lerLinhasDaRota null
                val fim = p[4].toIntOrNull() ?: return@lerLinhasDaRota null
                val intervalo = p[5].toIntOrNull() ?: return@lerLinhasDaRota null
                FaixaHorarioGtfs(p[1].toIntOrNull(), p[2], inicio, fim, intervalo)
            }
        }

    private fun <T> lerLinhasDaRota(
        arquivo: File,
        codigo: String,
        colunas: Int,
        converter: (List<String>) -> T?
    ): List<T> {
        if (!arquivo.exists()) return emptyList()
        val alvo = codigo.trim().uppercase()
        return try {
            arquivo.useLines { linhas ->
                linhas.mapNotNull { linha ->
                    val partes = linha.split('\t')
                    if (partes.size == colunas && partes[0].uppercase() == alvo) converter(partes) else null
                }.toList()
            }
        } catch (_: IOException) {
            emptyList()
        }
    }

    /** Resolve sempre o mesmo manifesto para índice, idade e geometria. */
    private fun arquivoDaGeração(nome: String): File? {
        if (!manifestFile.exists()) {
            // Migração: instalações antigas ainda não possuem manifesto.
            return File(context.filesDir, nome).takeIf { it.exists() }
        }
        val id = runCatching { manifestFile.readText(Charsets.UTF_8).trim() }.getOrNull()
            ?: return null
        if (!ID_GERAÇÃO.matches(id)) return null
        val raiz = generationsDir.canonicalFile
        val geração = File(raiz, id).canonicalFile
        if (geração.parentFile != raiz) return null
        return File(geração, nome)
    }

    override suspend fun baixarAtualizar(): Map<String, String> = withContext(Dispatchers.IO) {
        val temporario = File.createTempFile("gtfs_", ".zip", context.cacheDir)
        try {
            baixarArquivo(temporario)
            aplicarArquivo(temporario, context.filesDir)
        } finally {
            temporario.delete()
        }
    }

    private fun baixarArquivo(destino: File) {
        val request = Request.Builder().url(BuildConfig.GTFS_URL).get().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} ao baixar GTFS")
            val body = response.body ?: throw IOException("Resposta vazia")
            body.byteStream().use { input ->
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
    }

}
