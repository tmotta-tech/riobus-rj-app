package br.com.riobusrj.update

import br.com.riobusrj.data.network.ParseUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Contrato validado de `GET /app/versao`. Só existe uma instância desta classe
 * quando todo campo já passou pela checagem de [AtualizacaoManifestoParser] —
 * o resto do app nunca lida com o JSON bruto do servidor.
 */
data class AtualizacaoManifesto(
    val versionCode: Int,
    val versionName: String,
    val sha256: String,
    val size: Long,
    val minSdk: Int,
    /** Sempre absoluta e no mesmo host do Worker — [AtualizacaoManifestoParser] garante isso. */
    val url: String,
    val publishedAt: String?,
    val notes: String?
)

/**
 * Valida o manifesto remoto antes que ele possa disparar um download ou uma
 * instalação. Nada aqui toca rede ou Android — é o portão único entre "o que o
 * servidor mandou" e "o que o app confia".
 */
object AtualizacaoManifestoParser {
    /** Único schema que este cliente sabe interpretar; versões futuras exigem outro APK. */
    private const val SCHEMA_VERSION_SUPORTADA = 1

    /** Sideload de um APK maior que isso é sinal de manifesto malformado ou comprometido. */
    const val TAMANHO_MAXIMO_BYTES = 150L * 1024 * 1024

    private val SHA256_HEX = Regex("^[0-9a-fA-F]{64}$")

    @Serializable
    private data class ManifestoDto(
        val schemaVersion: Int = 0,
        val versionCode: Int = 0,
        val versionName: String = "",
        val sha256: String = "",
        val size: Long = 0,
        val minSdk: Int = 0,
        val url: String = "",
        val publishedAt: String? = null,
        val notes: String? = null
    )

    /** @return null quando o JSON é inválido ou qualquer regra de negócio falha. */
    fun parse(raw: String, baseUrl: String): AtualizacaoManifesto? {
        val dto = try {
            ParseUtils.json.decodeFromString<ManifestoDto>(raw)
        } catch (_: Exception) {
            return null
        }
        return validar(dto, baseUrl)
    }

    private fun validar(dto: ManifestoDto, baseUrl: String): AtualizacaoManifesto? {
        if (dto.schemaVersion != SCHEMA_VERSION_SUPORTADA) return null
        if (dto.versionCode <= 0) return null
        if (dto.versionName.isBlank()) return null
        if (!SHA256_HEX.matches(dto.sha256)) return null
        if (dto.size <= 0 || dto.size > TAMANHO_MAXIMO_BYTES) return null
        if (dto.minSdk <= 0) return null
        val urlResolvida = resolverUrlSegura(dto.url, baseUrl) ?: return null
        return AtualizacaoManifesto(
            versionCode = dto.versionCode,
            versionName = dto.versionName,
            sha256 = dto.sha256.lowercase(),
            size = dto.size,
            minSdk = dto.minSdk,
            url = urlResolvida,
            publishedAt = dto.publishedAt?.trim()?.takeIf(String::isNotEmpty),
            notes = dto.notes?.trim()?.take(500)?.takeIf(String::isNotEmpty)
        )
    }

    /**
     * Resolve a URL do APK contra a base do Worker e recusa qualquer coisa que
     * não seja HTTPS no MESMO host — um manifesto (ou um MITM) não pode mandar
     * o app baixar de outro servidor.
     */
    internal fun resolverUrlSegura(url: String, baseUrl: String): String? {
        if (url.isBlank()) return null
        val base = baseUrl.toHttpUrlOrNull() ?: return null
        val resolvida = base.resolve(url) ?: return null
        if (!resolvida.isHttps) return null
        if (!resolvida.host.equals(base.host, ignoreCase = true)) return null
        return resolvida.toString()
    }
}
