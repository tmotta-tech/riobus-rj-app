package br.com.riobusrj.data.source

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.network.ParseUtils
import br.com.riobusrj.data.network.ParseUtils.campo
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Parser defensivo do feed municipal SPPO, legado e atual. */
object SppoParser {

    private val saoPaulo = TimeZone.getTimeZone("America/Sao_Paulo")

    fun parseVeiculos(
        raw: String,
        linhasFiltro: Set<String>,
        agoraMs: Long = System.currentTimeMillis()
    ): List<Veiculo> {
        val registros = ParseUtils.parseTreeOrNull(raw) as? JsonArray ?: return emptyList()
        val filtroNorm = linhasFiltro.map { it.trim().uppercase(Locale.ROOT) }.toSet()
        val maisRecentes = HashMap<String, Registro>()

        for ((payloadIndex, element) in registros.withIndex()) {
            val objeto = element as? JsonObject ?: continue
            val prefixo = primeiroTexto(objeto, "ordem", "id_veiculo") ?: continue
            val linha = primeiroTexto(objeto, "linha", "servico") ?: continue
            val timestamp = timestampInfo(objeto, agoraMs)
            val atual = maisRecentes[prefixo]
            if (atual == null || registroMaisRecente(timestamp, payloadIndex, atual)) {
                maisRecentes[prefixo] = Registro(
                    prefixo = prefixo,
                    linhaCodigo = linha,
                    timestamp = timestamp,
                    payloadIndex = payloadIndex,
                    latitude = ParseUtils.toDoubleFlex(objeto.campo("latitude")),
                    longitude = ParseUtils.toDoubleFlex(objeto.campo("longitude")),
                    velocidadeKmh = ParseUtils.toDoubleFlex(objeto.campo("velocidade")),
                    sentido = normalizarSentido(primeiroTexto(objeto, "sentido")),
                    direcaoGraus = ParseUtils.toDoubleFlex(
                        objeto.campo("direcaoGraus", "direcao", "heading")
                    )?.toFloat()
                )
            }
        }
        return maisRecentes.values.mapNotNull { registro ->
            if (filtroNorm.isNotEmpty() && registro.linhaCodigo.uppercase(Locale.ROOT) !in filtroNorm) {
                return@mapNotNull null
            }
            if (!ParseUtils.coordenadaValida(registro.latitude, registro.longitude)) return@mapNotNull null
            Veiculo(
                prefixo = registro.prefixo,
                latitude = registro.latitude!!,
                longitude = registro.longitude!!,
                velocidadeKmh = registro.velocidadeKmh,
                timestampMs = registro.timestamp.effectiveMs,
                linhaCodigo = registro.linhaCodigo,
                sentido = registro.sentido,
                fonte = Fonte.SPPO,
                direcaoGraus = registro.direcaoGraus
            )
        }
    }

    private data class Registro(
        val prefixo: String,
        val linhaCodigo: String,
        val timestamp: TimestampInfo,
        val payloadIndex: Int,
        val latitude: Double?,
        val longitude: Double?,
        val velocidadeKmh: Double?,
        val sentido: String?,
        val direcaoGraus: Float?
    )

    private data class TimestampInfo(
        val principalMs: Long?,
        val auxiliarMs: Long?,
        val effectiveMs: Long,
        val temTimestamp: Boolean
    )

    private fun timestampInfo(objeto: JsonObject, agoraMs: Long): TimestampInfo {
        val gps = primeiroTimestamp(objeto, "datahora", "datetime")
        val envio = primeiroTimestamp(objeto, "datahoraenvio", "datetime_envio")
        val servidor = primeiroTimestamp(objeto, "datahoraservidor", "datetime_servidor")
        val auxiliar = listOfNotNull(envio, servidor).maxOrNull()
        val principal = gps ?: auxiliar
        return TimestampInfo(
            principalMs = principal,
            auxiliarMs = auxiliar,
            effectiveMs = principal ?: agoraMs,
            temTimestamp = principal != null
        )
    }

    private fun registroMaisRecente(
        candidato: TimestampInfo,
        candidatoIndex: Int,
        atual: Registro
    ): Boolean {
        val existente = atual.timestamp
        if (candidato.temTimestamp != existente.temTimestamp) {
            return candidato.temTimestamp
        }
        compareNullable(candidato.principalMs, existente.principalMs).let { if (it != 0) return it > 0 }
        compareNullable(candidato.auxiliarMs, existente.auxiliarMs).let { if (it != 0) return it > 0 }
        return candidatoIndex > atual.payloadIndex
    }

    private fun compareNullable(a: Long?, b: Long?): Int = when {
        a == null && b == null -> 0
        a == null -> -1
        b == null -> 1
        else -> a.compareTo(b)
    }

    private fun primeiroTexto(objeto: JsonObject, vararg nomes: String): String? =
        nomes.firstNotNullOfOrNull { nome ->
            (objeto[nome] as? JsonPrimitive)?.content?.trim()?.takeIf(String::isNotEmpty)
        }

    private fun primeiroTimestamp(objeto: JsonObject, vararg nomes: String): Long? =
        nomes.firstNotNullOfOrNull { nome -> toTimestamp(objeto[nome]) }

    private fun toTimestamp(element: JsonElement?): Long? {
        ParseUtils.toEpochMsFlex(element)?.let { return it }
        val value = (element as? JsonPrimitive)?.content?.trim() ?: return null
        if (value.endsWith("Z", ignoreCase = true)) {
            return parseLocalIso(value.dropLast(1))
        }
        return parseIso(value, "XXX") ?: parseLocalIso(value)
    }

    private fun parseLocalIso(value: String): Long? =
        parseIso(value, "", saoPaulo)

    private fun parseIso(value: String, offsetPattern: String, timeZone: TimeZone? = null): Long? {
        val patterns = if (offsetPattern.isEmpty()) {
            listOf("yyyy-MM-dd'T'HH:mm:ss.SSS", "yyyy-MM-dd'T'HH:mm:ss")
        } else {
            listOf(
                "yyyy-MM-dd'T'HH:mm:ss.SSS$offsetPattern",
                "yyyy-MM-dd'T'HH:mm:ss$offsetPattern"
            )
        }
        return patterns.firstNotNullOfOrNull { pattern ->
            runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    isLenient = false
                    timeZone?.let { this.timeZone = it }
                }.parse(value)?.time
            }.getOrNull()
        }
    }

    private fun normalizarSentido(value: String?): String? {
        val normalized = value?.trim()?.lowercase(Locale.ROOT)?.takeIf(String::isNotEmpty)
            ?: return null
        return when (normalized) {
            "1", "i", "ida", "inbound" -> "ida"
            "2", "v", "volta", "outbound" -> "volta"
            else -> normalized
        }
    }
}
