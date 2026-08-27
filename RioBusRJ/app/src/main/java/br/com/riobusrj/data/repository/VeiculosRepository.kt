package br.com.riobusrj.data.repository

import br.com.riobusrj.BuildConfig
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.network.getStringCapped
import br.com.riobusrj.data.source.BrtParser
import br.com.riobusrj.data.source.SppoParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Posições em tempo real dos feeds abertos da Prefeitura do Rio.
 *
 * As URLs são montadas com HttpUrl.Builder (encode correto de query — nunca
 * concatenação de string com input do usuário → sem injeção de URL).
 *
 * Uma fonte fora do ar NUNCA derruba a outra: o chamador trata cada uma
 * isoladamente e registra o estado dela.
 */
class VeiculosRepository(private val client: OkHttpClient) : VeiculosRepo {

    /**
     * SPPO: janela dos últimos [janelaSegundos] segundos. Janela curta = payload
     * pequeno = menos dados em 3G/4G. O filtro por linha é aplicado no parser.
     */
    override suspend fun buscarSppo(
        linhas: Set<String>,
        janelaSegundos: Long
    ): List<Veiculo> = withContext(Dispatchers.IO) {
        if (linhas.isEmpty()) return@withContext emptyList()
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("America/Sao_Paulo")
        }
        val agora = System.currentTimeMillis()
        val url = BuildConfig.SPPO_URL.toHttpUrl().newBuilder()
            .addQueryParameter("dataInicial", fmt.format(Date(agora - janelaSegundos * 1000)))
            .addQueryParameter("dataFinal", fmt.format(Date(agora)))
            .build()
        SppoParser.parseVeiculos(client.getStringCapped(url.toString(), forceNetwork = true), linhas)
    }

    /** BRT: um request devolve a frota toda; filtro opcional por linha. */
    override suspend fun buscarBrt(linhaFiltro: String?): List<Veiculo> =
        withContext(Dispatchers.IO) {
            val raw = client.getStringCapped(BuildConfig.BRT_URL, forceNetwork = true)
            BrtParser.parseVeiculos(raw, linhaFiltro)
        }
}
