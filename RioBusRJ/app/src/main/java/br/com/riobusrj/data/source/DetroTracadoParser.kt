package br.com.riobusrj.data.source

import br.com.riobusrj.data.model.OrigemTracado
import br.com.riobusrj.data.model.PontoGeografico
import br.com.riobusrj.data.model.SegmentoTracado
import br.com.riobusrj.data.model.TracadoFonte
import br.com.riobusrj.data.model.TracadoFrescor
import br.com.riobusrj.data.model.TracadoLinha
import br.com.riobusrj.data.model.TracadoProveniencia
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Parser do payload normalizado `/rotas/detro` do Worker. */
internal object DetroTracadoParser {
    private const val LATITUDE_MIN = -24.0
    private const val LATITUDE_MAX = -20.0
    private const val LONGITUDE_MIN = -46.0
    private const val LONGITUDE_MAX = -39.0
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(raw: String, linha: Long, empresa: Int, codigoComercial: String): TracadoLinha? {
        val root = try {
            json.parseToJsonElement(raw)
        } catch (_: IllegalArgumentException) {
            return null
        }
        val raizObjeto = root as? JsonObject
        val objeto = raizObjeto?.let { it["data"] as? JsonObject ?: it }
        if (listOfNotNull(raizObjeto, objeto).any { !contratoCompativel(it, linha, empresa) }) {
            return null
        }
        val elementos = when (objeto) {
            null -> root as? JsonArray
            else -> objeto["segmentos"] ?: objeto["segments"] ?: objeto["sentidos"]
        } ?: (objeto?.let { it["features"] })

        val segmentos = when {
            elementos is JsonArray -> elementos.mapIndexedNotNull { indice, elemento ->
                parseSegmento(elemento, indice, empresa, linha, proveniencia(objeto ?: raizObjeto))
            }
            objeto != null -> parseGeoJsonFeature(objeto, empresa, linha, proveniencia(objeto))
            else -> emptyList()
        }.filter { it.pontos.size >= 2 }

        return segmentos.takeIf { it.isNotEmpty() }?.let {
            TracadoLinha(
                idEmpresa = empresa,
                idInterno = linha.toLong(),
                codigoComercial = codigoComercial,
                segmentos = it,
                proveniencia = it.first().proveniencia
            )
        }
    }

    private fun parseGeoJsonFeature(
        root: JsonObject,
        empresa: Int,
        linha: Long,
        provenienciaPadrao: TracadoProveniencia?
    ): List<SegmentoTracado> {
        val features = root["features"] as? JsonArray ?: return emptyList()
        return features.mapIndexedNotNull { indice, feature ->
            val objeto = feature as? JsonObject ?: return@mapIndexedNotNull null
            val geometry = objeto["geometry"] as? JsonObject ?: return@mapIndexedNotNull null
            val pontos = pontos(geometry["coordinates"])
            segmento(
                pontos = pontos,
                sentido = sentido(objeto) ?: "segmento-${indice + 1}",
                empresa = empresa,
                linha = linha,
                proveniencia = proveniencia(objeto) ?: provenienciaPadrao,
                frescor = frescor(objeto),
                observadoEmMs = inteiroLongo(objeto, "observadoEm", "observedAt")
            )
        }
    }

    private fun parseSegmento(
        elemento: JsonElement,
        indice: Int,
        empresa: Int,
        linha: Long,
        provenienciaPadrao: TracadoProveniencia?
    ): SegmentoTracado? {
        val objeto = elemento as? JsonObject
        val pontosElemento = when {
            objeto == null -> elemento
            objeto["pontos"] != null -> objeto["pontos"]
            objeto["points"] != null -> objeto["points"]
            objeto["coordinates"] != null -> objeto["coordinates"]
            objeto["geometry"] is JsonObject -> (objeto["geometry"] as JsonObject)["coordinates"]
            else -> null
        }
        return segmento(
            pontos = pontos(pontosElemento),
            sentido = objeto?.let(::sentido) ?: "segmento-${indice + 1}",
            empresa = empresa,
            linha = linha,
            proveniencia = objeto?.let(::proveniencia) ?: provenienciaPadrao,
            frescor = objeto?.let(::frescor) ?: TracadoFrescor.UNKNOWN,
            observadoEmMs = objeto?.let { inteiroLongo(it, "observadoEm", "observedAt") }
        )
    }

    private fun segmento(
        pontos: List<PontoGeografico>,
        sentido: String,
        empresa: Int,
        linha: Long,
        proveniencia: TracadoProveniencia?,
        frescor: TracadoFrescor = TracadoFrescor.UNKNOWN,
        observadoEmMs: Long? = null
    ): SegmentoTracado? {
        val limpos = pontos.fold(ArrayList<PontoGeografico>(pontos.size)) { acumulado, ponto ->
            if (acumulado.lastOrNull() != ponto) acumulado += ponto
            acumulado
        }
        if (limpos.size < 2) return null
        return SegmentoTracado(
            origem = OrigemTracado(TracadoFonte.DETRO, idEmpresa = empresa, idInterno = linha),
            sentido = sentido.trim().ifBlank { "desconhecido" },
            pontos = limpos,
            frescor = frescor,
            observadoEmMs = observadoEmMs,
            proveniencia = proveniencia ?: TracadoProveniencia.DETRO_OFICIAL
        )
    }

    private fun pontos(elemento: JsonElement?): List<PontoGeografico> {
        val array = elemento as? JsonArray ?: return emptyList()
        if (array.isEmpty()) return emptyList()
        val primeiro = array.first()
        return when {
            primeiro is JsonObject -> array.mapNotNull(::pontoObjeto)
            primeiro is JsonArray -> array.mapNotNull(::pontoArray)
            else -> emptyList()
        }
    }

    private fun pontoObjeto(elemento: JsonElement): PontoGeografico? {
        val objeto = elemento as? JsonObject ?: return null
        val latitude = numero(objeto, "latitude", "lat")
        val longitude = numero(objeto, "longitude", "lon", "lng")
        return pontoValido(latitude, longitude)
    }

    /** GeoJSON usa [longitude, latitude], ao contrário dos objetos DETRO. */
    private fun pontoArray(elemento: JsonElement): PontoGeografico? {
        val array = elemento as? JsonArray ?: return null
        val longitude = (array.getOrNull(0) as? JsonPrimitive)?.content?.toDoubleOrNull()
        val latitude = (array.getOrNull(1) as? JsonPrimitive)?.content?.toDoubleOrNull()
        return pontoValido(latitude, longitude)
    }

    private fun pontoValido(latitude: Double?, longitude: Double?): PontoGeografico? {
        if (latitude == null || longitude == null) return null
        if (!latitude.isFinite() || !longitude.isFinite()) return null
        if (latitude !in LATITUDE_MIN..LATITUDE_MAX) return null
        if (longitude !in LONGITUDE_MIN..LONGITUDE_MAX) return null
        return PontoGeografico(latitude, longitude)
    }

    private fun numero(objeto: JsonObject, vararg nomes: String): Double? =
        nomes.asSequence()
            .mapNotNull { (objeto[it] as? JsonPrimitive)?.content?.toDoubleOrNull() }
            .firstOrNull()

    private fun valor(objeto: JsonObject, vararg nomes: String): String? =
        nomes.asSequence()
            .mapNotNull { (objeto[it] as? JsonPrimitive)?.content }
            .firstOrNull { it.isNotBlank() }

    private fun sentido(objeto: JsonObject): String? =
        valor(objeto, "sentido", "direction")
            ?: (objeto["properties"] as? JsonObject)?.let {
                valor(it, "sentido", "direction")
            }

    private fun frescor(objeto: JsonObject): TracadoFrescor = when (
        valor(objeto, "estado", "state")?.trim()?.lowercase()
    ) {
        "fresh" -> TracadoFrescor.FRESH
        "stale" -> TracadoFrescor.STALE
        else -> TracadoFrescor.UNKNOWN
    }

    private fun proveniencia(objeto: JsonObject?): TracadoProveniencia? {
        objeto ?: return null
        val marcador = valor(objeto, "proveniencia", "provenance", "origem", "fonte")
            ?.trim()
            ?.uppercase()
        val aproximado = valor(objeto, "aproximado", "approximate")
            ?.equals("true", ignoreCase = true) == true
        return when {
            aproximado -> TracadoProveniencia.RECONSTRUIDO_APROXIMADO
            marcador in setOf(
                "DETRO_RECONSTRUIDO",
                "DETRO_RECONSTRUIDO_APROXIMADO",
                "DETRO_FALLBACK",
                "RECONSTRUIDO_APROXIMADO",
                "RECONSTRUCTED"
            ) -> TracadoProveniencia.RECONSTRUIDO_APROXIMADO
            marcador == "GTFS" || marcador == "GTFS_OFICIAL" -> TracadoProveniencia.GTFS_OFICIAL
            marcador == "DETRO" || marcador == "DETRO_OFICIAL" ->
                TracadoProveniencia.DETRO_OFICIAL
            else -> null
        }
    }

    private fun inteiroLongo(objeto: JsonObject, vararg nomes: String): Long? =
        nomes.asSequence()
            .mapNotNull { (objeto[it] as? JsonPrimitive)?.content?.toLongOrNull() }
            .firstOrNull()

    private fun contratoCompativel(objeto: JsonObject, linha: Long, empresa: Int): Boolean {
        val versao = inteiroLongo(objeto, "schemaVersion")
        if (versao != null && versao != 1L) return false
        val empresaRecebida = inteiroLongo(objeto, "empresa")
        if (empresaRecebida != null && empresaRecebida != empresa.toLong()) return false
        val linhaRecebida = inteiroLongo(objeto, "linha")
        if (linhaRecebida != null && linhaRecebida != linha) return false
        val fonte = valor(objeto, "fonte")?.trim()?.uppercase()
        return fonte == null || fonte in setOf(
            "DETRO",
            "DETRO_RECONSTRUIDO",
            "DETRO_RECONSTRUIDO_APROXIMADO",
            "DETRO_FALLBACK",
            "DETRO_OFICIAL"
        )
    }
}
