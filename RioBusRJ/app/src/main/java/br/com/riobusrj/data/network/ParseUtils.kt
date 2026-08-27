package br.com.riobusrj.data.network

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Utilitários de parsing DEFENSIVO, compartilhados pelos três parsers.
 * Regra de ouro: dado externo nunca é confiável — qualquer campo pode vir
 * ausente, vazio, com tipo trocado, vírgula decimal ou lixo HTML na frente.
 */
object ParseUtils {

    /** JSON tolerante: ignora campos desconhecidos e aceita literais relaxados. */
    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    /**
     * Feeds podem vir com preâmbulo HTML (warnings de servidor): isso podem vir
     * ANTES do JSON (ex.: "<br /><b>Warning</b>: ... [{...}]").
     * Localiza o primeiro bloco balanceado que seja JSON válido. Warnings do
     * PHP podem conter seus próprios colchetes antes do payload real.
     * Nunca interpretamos/renderizamos o HTML descartado (evita injeção).
     */
    fun sanitizeJson(raw: String): String = JsonFraming.extract(raw)

    /** Parse seguro para árvore JSON; retorna null em vez de lançar. */
    fun parseTreeOrNull(raw: String): JsonElement? = try {
        json.parseToJsonElement(sanitizeJson(raw))
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    /**
     * Converte "−22,88946" / "-22.88946" / -22.88946 (number) em Double.
     * Vírgula decimal (comum no feed SPPO) é normalizada.
     */
    fun toDoubleFlex(el: JsonElement?): Double? {
        val prim = el as? JsonPrimitive ?: return null
        prim.doubleOrNull?.let { return it }
        return prim.content.trim().replace(",", ".").toDoubleOrNull()
    }

    fun toDoubleFlex(s: String?): Double? =
        s?.trim()?.replace(",", ".")?.toDoubleOrNull()

    /** Epoch em ms vindo como número ou string. Rejeita valores absurdos. */
    fun toEpochMsFlex(el: JsonElement?): Long? {
        val prim = el as? JsonPrimitive ?: return null
        val v = prim.longOrNull ?: prim.content.trim().toLongOrNull() ?: return null
        // Sanidade: entre 2001 e 2100 (em ms). Evita epoch em segundos ou lixo.
        return if (v in 1_000_000_000_000L..4_102_444_800_000L) v else null
    }

    fun toEpochMsFlex(s: String?): Long? {
        val v = s?.trim()?.toLongOrNull() ?: return null
        return if (v in 1_000_000_000_000L..4_102_444_800_000L) v else null
    }

    /** Valida coordenada dentro da região metropolitana ampliada do RJ. */
    fun coordenadaValida(lat: Double?, lon: Double?): Boolean =
        lat != null && lon != null &&
            lat in -23.6..-22.0 && lon in -44.4..-42.5 &&
            !(lat == 0.0 && lon == 0.0)

    /** Busca um campo em várias grafias possíveis (raiz do objeto). */
    fun JsonObject.campo(vararg nomes: String): JsonElement? {
        for (n in nomes) this[n]?.let { return it }
        return null
    }
}
