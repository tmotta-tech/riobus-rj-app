package br.com.riobusrj.data.repository

import br.com.riobusrj.BuildConfig
import br.com.riobusrj.data.model.LinhaDetro
import br.com.riobusrj.data.network.ParseUtils
import br.com.riobusrj.data.network.getStringCapped
import br.com.riobusrj.data.source.DetroNormalizador
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/**
 * Busca o catálogo DETRO pelo Worker (/catalogo) — o guid vive só no servidor,
 * então o APK de release não precisa dele. Retorna lista vazia se o worker não
 * estiver configurado ou falhar (o chamador decide o fallback).
 */
object DetroCatalogoWorker {

    data class Resultado(
        val linhas: List<LinhaDetro>,
        val geradoEm: Long,
        val catalogoVencido: Boolean
    )

    @Serializable
    private data class LinhaDto(val id: Long = 0, val empresa: Int = 0, val descricao: String = "")

    @Serializable
    private data class Resposta(
        val linhas: List<LinhaDto> = emptyList(),
        val geradoEm: Long = 0,
        val catalogoVencido: Boolean = true
    )

    fun baixar(client: OkHttpClient, forcarRede: Boolean = false): Resultado? {
        if (BuildConfig.WORKER_URL.isBlank()) return null
        return try {
            val urlBuilder = BuildConfig.WORKER_URL.toHttpUrl().newBuilder()
                .addPathSegment("catalogo")
            val url = urlBuilder.build()
            parsearResposta(
                ParseUtils.sanitizeJson(
                    client.getStringCapped(url.toString(), forceNetwork = forcarRede)
                )
            )
        } catch (_: Exception) {
            null
        }
    }

    internal fun parsearResposta(json: String): Resultado {
        val resp: Resposta = ParseUtils.json.decodeFromString(json)
        return Resultado(
            linhas = resp.linhas.mapNotNull { d ->
                if (d.id <= 0 || d.descricao.isBlank()) return@mapNotNull null
                LinhaDetro(
                    idInterno = d.id,
                    idEmpresa = d.empresa,
                    codigoComercial = DetroNormalizador.codigoInicial(d.descricao),
                    descricao = d.descricao.trim(),
                    cnpjOperadora = ""
                )
            },
            geradoEm = resp.geradoEm,
            catalogoVencido = resp.catalogoVencido
        )
    }
}
