package br.com.riobusrj.data.repository

import br.com.riobusrj.BuildConfig
import br.com.riobusrj.data.model.LinhaDetro
import br.com.riobusrj.data.model.TracadoLinha
import br.com.riobusrj.data.network.getStringCapped
import br.com.riobusrj.data.source.DetroTracadoParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.IOException

/** Busca geometrias normalizadas pelo Worker, sem conhecer a origem. */
internal class DetroTracadoRepository(
    private val client: OkHttpClient,
    private val workerUrl: String = BuildConfig.WORKER_URL
) : TracadoRepo {
    override suspend fun tracados(linhas: List<LinhaDetro>): List<TracadoLinha> =
        withContext(Dispatchers.IO) {
            if (workerUrl.isBlank()) return@withContext emptyList()
            // Em paralelo, mas com teto: cada linha é uma requisição independente ao Worker.
            val permissoes = Semaphore(MAX_CONCORRENCIA)
            linhas.distinctBy { it.idEmpresa to it.idInterno }
                .map { linha -> async { permissoes.withPermit { buscar(linha) } } }
                .awaitAll()
                .filterNotNull()
        }

    private fun buscar(linha: LinhaDetro): TracadoLinha? = try {
        val url = workerUrl.toHttpUrl().newBuilder()
            .addPathSegment("rotas")
            .addPathSegment("detro")
            .addQueryParameter("empresa", linha.idEmpresa.toString())
            .addQueryParameter("linha", linha.idInterno.toString())
            .build()
        DetroTracadoParser.parse(
            raw = client.getStringCapped(url.toString()),
            linha = linha.idInterno,
            empresa = linha.idEmpresa,
            codigoComercial = linha.codigoComercial
        )
    } catch (_: IOException) {
        null
    }

    private companion object {
        const val MAX_CONCORRENCIA = 3
    }
}
