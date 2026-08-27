package br.com.riobusrj.data.network

import android.content.Context
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Cliente HTTP único do app, otimizado para redes móveis (3G/4G):
 *
 * - gzip transparente (OkHttp envia Accept-Encoding: gzip e descomprime sozinho);
 * - cache HTTP em disco de 10 MB (respostas repetidas não gastam dados);
 * - timeouts curtos: em 3G é melhor falhar rápido e re-tentar no próximo ciclo
 *   de polling do que travar a UI esperando 60s;
 * - limite de tamanho de corpo lido em memória (guarda contra respostas
 *   anômalas/gigantes que causariam OOM em aparelhos modestos).
 *
 * Segurança:
 * - Somente HTTPS (reforçado pelo networkSecurityConfig);
 * - TLS moderno por padrão do OkHttp (ConnectionSpec.MODERN_TLS);
 * - User-Agent próprio; nenhum identificador de usuário ou de instalação é enviado.
 */
object HttpClientFactory {

    private const val CACHE_SIZE_BYTES = 10L * 1024 * 1024

    /**
     * Cliente para downloads grandes (GTFS, ~25 MB).
     *
     * O `callTimeout` de 30 s do cliente padrão cobre a chamada INTEIRA,
     * incluindo a leitura do corpo — o que exigiria 6,7 Mbps sustentados e
     * fazia o download falhar em Wi-Fi mediano e em 4G. Aqui ele é desligado e
     * a proteção fica no `readTimeout`, que age sobre a ociosidade entre
     * blocos: uma conexão que morre no meio ainda aborta em 60 s, mas uma
     * conexão lenta e viva termina o trabalho.
     *
     * `newBuilder()` compartilha pool de conexões, cache e interceptors com o
     * cliente principal, então não custa nada.
     */
    fun paraDownloadGrande(base: OkHttpClient): OkHttpClient = base.newBuilder()
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun create(context: Context): OkHttpClient =
        OkHttpClient.Builder()
            .cache(Cache(File(context.cacheDir, "http_cache"), CACHE_SIZE_BYTES))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("User-Agent", "RioBusRJ/1.0 (Android)")
                    .build()
                chain.proceed(request)
            }
            .build()
}

/** Limite de leitura em memória (respostas de GPS legítimas ficam bem abaixo disso). */
const val MAX_BODY_BYTES = 12L * 1024 * 1024

/**
 * Executa GET e devolve o corpo como String com limite de tamanho.
 * Lança IOException com mensagem amigável em falha de rede/HTTP.
 */
@Throws(IOException::class)
fun OkHttpClient.getStringCapped(url: String, forceNetwork: Boolean = false): String {
    val builder = Request.Builder().url(url).get()
    if (forceNetwork) builder.cacheControl(CacheControl.FORCE_NETWORK)
    newCall(builder.build()).execute().use { resp: Response ->
        if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
        val body = resp.body ?: throw IOException("Resposta vazia")
        val source = body.source()
        // Lê no máximo MAX_BODY_BYTES + 1 para detectar estouro sem carregar tudo.
        source.request(MAX_BODY_BYTES + 1)
        if (source.buffer.size > MAX_BODY_BYTES) {
            throw IOException("Resposta excede o limite de ${MAX_BODY_BYTES / 1024 / 1024} MB")
        }
        return source.buffer.readUtf8()
    }
}
