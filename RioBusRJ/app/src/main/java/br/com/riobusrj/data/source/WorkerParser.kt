package br.com.riobusrj.data.source

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.ResultadoWorker
import br.com.riobusrj.data.model.StatusFonte
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.network.ParseUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString

/**
 * Parser da resposta do Worker agregador (cloudflare-worker/) — puro,
 * testável em JVM. O Worker já entrega o modelo comum normalizado; ainda
 * assim validamos tudo (o Worker também é um serviço externo).
 */
object WorkerParser {

    @Serializable
    data class Dto(
        val prefixo: String = "",
        val latitude: Double = Double.NaN,
        val longitude: Double = Double.NaN,
        val velocidadeKmh: Double? = null,
        val timestampMs: Long = 0,
        val linhaCodigo: String = "",
        val linhaNome: String? = null,
        val sentido: String? = null,
        val direcaoGraus: Double? = null,
        val fonte: String = "",
        val rotaId: Long? = null,
        val paradoDesdeMs: Long? = null,
        val atrasado: Boolean = false
    )

    @Serializable
    data class StatusFonteDto(
        val ok: Boolean = true,
        val estado: String? = null,
        val veiculos: Int = 0,
        val falhas: Int = 0,
        val observadoEm: Long? = null,
        val dadosEm: Long? = null
    )

    @Serializable
    data class Resposta(
        val veiculos: List<Dto> = emptyList(),
        val falhas: List<String> = emptyList(),
        val statusFontes: Map<String, StatusFonteDto> = emptyMap()
    )

    /** @return veículos válidos + lista de falhas reportadas pelo Worker. */
    fun parse(
        raw: String,
        agoraMs: Long = System.currentTimeMillis()
    ): ResultadoWorker {
        val resp: Resposta = try {
            ParseUtils.json.decodeFromString(ParseUtils.sanitizeJson(raw))
        } catch (_: Exception) {
            return ResultadoWorker(emptyList(), listOf("resposta do worker inválida"))
        }

        val statusFontes = resp.statusFontes.mapNotNull { (nome, dto) ->
            val fonte = nome.toFonte() ?: return@mapNotNull null
            val estado = when (dto.estado?.lowercase()) {
                "fresh" -> EstadoFonte.FRESH
                "empty" -> EstadoFonte.EMPTY
                "stale" -> EstadoFonte.STALE
                "error" -> EstadoFonte.ERROR
                else -> when {
                    !dto.ok -> EstadoFonte.ERROR
                    dto.veiculos == 0 -> EstadoFonte.EMPTY
                    else -> EstadoFonte.FRESH
                }
            }
            fonte to StatusFonte(
                estado = estado,
                observadoEmMs = dto.observadoEm?.takeIf { it in TEMPO_MINIMO..TEMPO_MAXIMO },
                veiculos = dto.veiculos.coerceAtLeast(0),
                dadosEmMs = dto.dadosEm?.takeIf { it in TEMPO_MINIMO..TEMPO_MAXIMO }
            )
        }.toMap()

        val veiculos = resp.veiculos.mapNotNull { d ->
            val fonte = d.fonte.toFonte() ?: return@mapNotNull null
            if (d.prefixo.isBlank() || d.linhaCodigo.isBlank()) return@mapNotNull null
            val lat = d.latitude.takeUnless { it.isNaN() }
            val lon = d.longitude.takeUnless { it.isNaN() }
            if (!ParseUtils.coordenadaValida(lat, lon)) return@mapNotNull null

            Veiculo(
                prefixo = d.prefixo,
                latitude = lat!!,
                longitude = lon!!,
                velocidadeKmh = d.velocidadeKmh,
                timestampMs = d.timestampMs.takeIf { it in TEMPO_MINIMO..TEMPO_MAXIMO } ?: 0L,
                linhaCodigo = d.linhaCodigo,
                linhaNome = d.linhaNome,
                sentido = d.sentido,
                fonte = fonte,
                direcaoGraus = d.direcaoGraus?.takeUnless { it.isNaN() }?.toFloat(),
                rotaId = d.rotaId,
                recebidoEmMs = statusFontes[fonte]?.observadoEmMs ?: agoraMs,
                paradoDesdeMs = d.paradoDesdeMs?.takeIf { it in 1_000_000_000_000L..4_102_444_800_000L },
                sinalAtrasado = d.atrasado
            )
        }
        // Uma fonte só pode ser apresentada como "ao vivo" quando há
        // evidência temporal observável. Respostas antigas do Worker podem
        // trazer veículos válidos, mas sem timestamp GPS; nesse caso o
        // estado FRESH seria enganoso e também habilitaria alertas indevidos.
        // O DETRO nunca manda o horário: ali a falta dele não é sinal atrasado.
        // Fica o estado da consulta, e a tela diz que o horário não veio.
        val statusFontesAjustados = statusFontes.mapValues { (fonte, status) ->
            val temTimestampDesconhecido = veiculos.any {
                it.fonte == fonte && it.timestampMs <= 0L
            }
            if (
                status.estado == EstadoFonte.FRESH &&
                temTimestampDesconhecido &&
                status.dadosEmMs == null
            ) {
                if (fonte == Fonte.DETRO) status.copy(semHorarioGps = true)
                else status.copy(estado = EstadoFonte.STALE)
            } else {
                status
            }
        }
        val falhasTipadas = resp.statusFontes
            .filterValues { !it.ok }
            .keys
            .map { "Falha na fonte $it" }
        return ResultadoWorker(
            veiculos,
            (resp.falhas + falhasTipadas).distinct(),
            statusFontesAjustados
        )
    }

    private fun String.toFonte(): Fonte? = when (uppercase()) {
        "DETRO" -> Fonte.DETRO
        "SPPO" -> Fonte.SPPO
        "BRT" -> Fonte.BRT
        else -> null
    }

    private const val TEMPO_MINIMO = 1_000_000_000_000L
    private const val TEMPO_MAXIMO = 4_102_444_800_000L
}
