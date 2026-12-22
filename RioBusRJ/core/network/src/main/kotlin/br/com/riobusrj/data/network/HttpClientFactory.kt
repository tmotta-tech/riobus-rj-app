package br.com.riobusrj.data.network

import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Cliente HTTP único do app, configurado para redes móveis e leitura limitada. */
object HttpClientFactory {

    private const val CACHE_SIZE_BYTES = 10L * 1024 * 1024

    /** Cliente sem limite total de chamada para downloads grandes, mas com timeout de inatividade. */
    fun paraDownloadGrande(base: OkHttpClient): OkHttpClient = base.newBuilder()
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun create(
        cacheDirectory: File,
        installationIdProvider: InstallationIdProvider,
        workerUrl: String,
        versaoApp: String? = null,
    ): OkHttpClient {
        val workerHost = workerUrl.toHttpUrlOrNull()?.host

        return OkHttpClient.Builder()
            .cache(Cache(File(cacheDirectory, "http_cache"), CACHE_SIZE_BYTES))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("User-Agent", userAgent(chain.request().url.host, workerHost, versaoApp))
                    .build()
                chain.proceed(request)
            }
            .addNetworkInterceptor { chain ->
                val request = chain.request()
                val requestWithIdentity = workerHost
                    ?.takeIf { request.url.host.equals(it, ignoreCase = true) }
                    ?.let { request.withWorkerIdentity(it, installationIdProvider.get()) }
                    ?: request.withoutWorkerIdentity()
                chain.proceed(requestWithIdentity)
            }
            .build()
    }
}

/**
 * A versão real vai só para o Worker, onde mostra nos logs quem ainda usa
 * versão antiga. As outras origens (ITS, no caminho direto) seguem vendo o
 * texto genérico de sempre.
 */
internal fun userAgent(host: String, workerHost: String?, versaoApp: String?): String =
    if (versaoApp != null && workerHost != null && host.equals(workerHost, ignoreCase = true)) {
        "RioBusRJ/$versaoApp (Android)"
    } else {
        "RioBusRJ/1.0 (Android)"
    }

/** Limite de leitura em memória (respostas de GPS legítimas ficam bem abaixo disso). */
const val MAX_BODY_BYTES = 12L * 1024 * 1024

/** Executa GET e devolve o corpo como String com limite de tamanho. */
@Throws(IOException::class)
fun OkHttpClient.getStringCapped(url: String, forceNetwork: Boolean = false): String {
    val builder = Request.Builder().url(url).get()
    if (forceNetwork) builder.cacheControl(CacheControl.FORCE_NETWORK)
    newCall(builder.build()).execute().use { resp: Response ->
        if (!resp.isSuccessful) {
            throw HttpStatusException(
                statusCode = resp.code,
                retryAfterHeader = resp.header("Retry-After")
            )
        }
        val body = resp.body ?: throw IOException("Resposta vazia")
        val source = body.source()
        source.request(MAX_BODY_BYTES + 1)
        if (source.buffer.size > MAX_BODY_BYTES) {
            throw IOException("Resposta excede o limite de ${MAX_BODY_BYTES / 1024 / 1024} MB")
        }
        return source.buffer.readUtf8()
    }
}
