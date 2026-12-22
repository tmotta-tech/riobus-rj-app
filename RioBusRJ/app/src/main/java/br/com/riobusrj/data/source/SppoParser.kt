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

    /**
     * Payload inteiro com o GPS mais novo acima disto não é a janela de agora
     * (foi o erro de fuso de setembro de 2026): nada é mostrado.
     */
    const val MAX_IDADE_GPS_MS = 5 * 60_000L

    /**
     * Por ônibus, o teto é o do atraso da origem: estar na janela consultada
     * (filtrada pelo recebimento no servidor) já prova que ele segue
     * transmitindo. Mesmo valor do Worker (MAX_IDADE_GPS_SPPO_ATRASADO_MS).
     */
    const val MAX_IDADE_GPS_ONIBUS_MS = 30 * 60_000L

    private const val FUTURO_TOLERAVEL_MS = 2 * 60_000L

    /**
     * GPS mais velho que isto, num ônibus que a origem ainda publica, é atraso da
     * origem: sai com `sinalAtrasado` (mesma regra do Worker, LIMIAR_ATRASO_SPPO_MS).
     */
    const val LIMIAR_ATRASO_MS = 2 * 60_000L

    fun parseVeiculos(
        raw: String,
        linhasFiltro: Set<String>,
        /** Instante da consulta. Sem ele não há corte por idade do GPS. */
        agoraMs: Long? = null
    ): List<Veiculo> {
        val registros = ParseUtils.parseTreeOrNull(raw) as? JsonArray ?: return emptyList()
        return parseRegistros(registros, linhasFiltro, agoraMs, cortarPayloadVelho = true)
    }

    /**
     * Respostas da API ITS (`its.mobilidade.rio`), que substitui a `/gps/sppo` desligada
     * até 30/11/2026. O envelope é `{data: [...]}` com os campos `id_veiculo`, `servico`,
     * `sentido` e `datetime`, que [parseVeiculos] já entende. Várias respostas (minuto
     * corrente e anterior) entram juntas; por ônibus vale a posição mais nova.
     *
     * Sem o corte de "payload inteiro velho": a resposta é de uma linha só, e um ônibus
     * atrasado não diz nada sobre a fonte (mesma regra do Worker, `parseItsPayload`).
     *
     * @return null se nenhuma resposta tem o formato esperado.
     */
    fun parseItsVeiculos(
        corpos: List<String>,
        linhasFiltro: Set<String>,
        agoraMs: Long
    ): List<Veiculo>? {
        val registros = ArrayList<JsonElement>()
        var reconhecido = false
        for (corpo in corpos) {
            val dados = (ParseUtils.parseTreeOrNull(corpo) as? JsonObject)?.get("data") as? JsonArray ?: continue
            reconhecido = true
            registros.addAll(dados)
        }
        if (!reconhecido) return null
        return parseRegistros(JsonArray(registros), linhasFiltro, agoraMs, cortarPayloadVelho = false)
            .filter { it.timestampMs <= agoraMs + FUTURO_TOLERAVEL_MS }
    }

    private fun parseRegistros(
        registros: JsonArray,
        linhasFiltro: Set<String>,
        agoraMs: Long?,
        cortarPayloadVelho: Boolean
    ): List<Veiculo> {
        val filtroNorm = linhasFiltro.map { it.trim().uppercase(Locale.ROOT) }.toSet()
        val maisRecentes = HashMap<String, Registro>()

        for ((payloadIndex, element) in registros.withIndex()) {
            val objeto = element as? JsonObject ?: continue
            val prefixo = primeiroTexto(objeto, "ordem", "id_veiculo") ?: continue
            val linha = primeiroTexto(objeto, "linha", "servico") ?: continue
            val timestamp = timestampInfo(objeto)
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
        // Payload inteiro velho: a janela consultada não é a de agora (foi o que
        // aconteceu quando a origem passou a gravar em UTC). Nada é mostrado.
        val maisNovoMs = maisRecentes.values
            .map { it.timestamp.effectiveMs }
            .filter { agoraMs == null || it <= agoraMs + FUTURO_TOLERAVEL_MS }
            .maxOrNull() ?: 0L
        if (cortarPayloadVelho && agoraMs != null && maisNovoMs > 0 && agoraMs - maisNovoMs > MAX_IDADE_GPS_MS) return emptyList()

        // Ônibus sem sentido estão fora de viagem (garagem, pátio): em 24/09/2026,
        // 80% deles estavam a mais de 300 m do traçado. Só vale para a linha que
        // tem algum veículo com sentido, porque há operações que nunca o informam.
        val linhasComSentido = maisRecentes.values
            .filter { it.sentido != null }
            .map { it.linhaCodigo.uppercase(Locale.ROOT) }
            .toSet()

        return maisRecentes.values.mapNotNull { registro ->
            val linha = registro.linhaCodigo.uppercase(Locale.ROOT)
            if (filtroNorm.isNotEmpty() && linha !in filtroNorm) {
                return@mapNotNull null
            }
            if (!ParseUtils.coordenadaValida(registro.latitude, registro.longitude)) return@mapNotNull null
            if (registro.sentido == null && linha in linhasComSentido) return@mapNotNull null
            val ts = registro.timestamp.effectiveMs
            if (agoraMs != null && ts > 0 && agoraMs - ts > MAX_IDADE_GPS_ONIBUS_MS) return@mapNotNull null
            Veiculo(
                prefixo = registro.prefixo,
                latitude = registro.latitude!!,
                longitude = registro.longitude!!,
                velocidadeKmh = registro.velocidadeKmh,
                timestampMs = registro.timestamp.effectiveMs,
                linhaCodigo = registro.linhaCodigo,
                sentido = registro.sentido,
                fonte = Fonte.SPPO,
                direcaoGraus = registro.direcaoGraus,
                sinalAtrasado = agoraMs != null && ts > 0 && agoraMs - ts > LIMIAR_ATRASO_MS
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

    private fun timestampInfo(objeto: JsonObject): TimestampInfo {
        val gps = primeiroTimestamp(objeto, "datahora", "datetime")
        val envio = primeiroTimestamp(objeto, "datahoraenvio", "datetime_envio")
        val servidor = primeiroTimestamp(objeto, "datahoraservidor", "datetime_servidor")
        val auxiliar = listOfNotNull(envio, servidor).maxOrNull()
        val principal = gps ?: auxiliar
        return TimestampInfo(
            principalMs = principal,
            auxiliarMs = auxiliar,
            effectiveMs = principal ?: 0L,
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
        // "Z" é UTC de verdade desde setembro de 2026 (em agosto marcava o
        // relógio do Rio). O padrão "XXX" aceita tanto "Z" quanto "-03:00".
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
