package br.com.riobusrj.data.network

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/** Utilitários de parsing defensivo compartilhados pelas fontes externas. */
object ParseUtils {
    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    fun sanitizeJson(raw: String): String = JsonFraming.extract(raw)

    fun parseTreeOrNull(raw: String): JsonElement? = try {
        json.parseToJsonElement(sanitizeJson(raw))
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    fun toDoubleFlex(el: JsonElement?): Double? {
        val prim = el as? JsonPrimitive ?: return null
        prim.doubleOrNull?.let { return it }
        return prim.content.trim().replace(",", ".").toDoubleOrNull()
    }

    fun toDoubleFlex(s: String?): Double? =
        s?.trim()?.replace(",", ".")?.toDoubleOrNull()

    fun toEpochMsFlex(el: JsonElement?): Long? {
        val prim = el as? JsonPrimitive ?: return null
        val value = prim.longOrNull ?: prim.content.trim().toLongOrNull() ?: return null
        return if (value in 1_000_000_000_000L..4_102_444_800_000L) value else null
    }

    fun toEpochMsFlex(s: String?): Long? {
        val value = s?.trim()?.toLongOrNull() ?: return null
        return if (value in 1_000_000_000_000L..4_102_444_800_000L) value else null
    }

    fun coordenadaValida(lat: Double?, lon: Double?): Boolean =
        lat != null && lon != null &&
            lat in -23.6..-22.0 && lon in -44.4..-42.5 &&
            !(lat == 0.0 && lon == 0.0)

    fun JsonObject.campo(vararg nomes: String): JsonElement? {
        for (nome in nomes) this[nome]?.let { return it }
        return null
    }
}
