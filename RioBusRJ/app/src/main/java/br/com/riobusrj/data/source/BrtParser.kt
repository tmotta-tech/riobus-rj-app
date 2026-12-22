package br.com.riobusrj.data.source

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.network.ParseUtils
import br.com.riobusrj.util.GeoUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString

/**
 * Parser BRT (dados.mobilidade.rio/gps/brt) — puro, testável em JVM.
 *
 * Diferenças vs. SPPO (seção 3.2 da doc): envelope é OBJETO {veiculos:[...]},
 * números nativos com ponto decimal, e traz `direcao` (heading em graus) e
 * `trajeto` legível.
 */
object BrtParser {

    /** Sinal mais velho que isso é frota parada: o feed repete o último `dataHora` por horas. */
    const val MAX_IDADE_PING_MS = 10L * 60_000

    @Serializable
    data class BrtDto(
        val codigo: String = "",
        val placa: String = "",
        val linha: String = "",
        val latitude: Double = Double.NaN,
        val longitude: Double = Double.NaN,
        val dataHora: Long = 0,
        val velocidade: Double = Double.NaN,
        val id_migracao_trajeto: String = "",
        val sentido: String = "",
        val trajeto: String = "",
        val hodometro: Double = 0.0,
        val direcao: Double = Double.NaN,
        val ignicao: Int? = null,
        val capacidadePeVeiculo: Int = 0,
        val capacidadeSentadoVeiculo: Int = 0
    )

    @Serializable
    data class Envelope(val veiculos: List<BrtDto> = emptyList())

    /**
     * @param linhaFiltro se não-nulo, mantém só essa linha (ex.: "22").
     */
    fun parseVeiculos(
        raw: String,
        linhaFiltro: String? = null,
        agoraMs: Long = System.currentTimeMillis()
    ): List<Veiculo> {
        val env: Envelope = try {
            ParseUtils.json.decodeFromString(ParseUtils.sanitizeJson(raw))
        } catch (_: Exception) {
            return emptyList()
        }

        val filtro = linhaFiltro?.trim()?.uppercase()

        return env.veiculos.mapNotNull { dto ->
            // linha "0" = veículo sem serviço atribuído → não interessa ao passageiro
            if (dto.linha.isBlank() || dto.linha == "0") return@mapNotNull null
            if (filtro != null && dto.linha.trim().uppercase() != filtro) return@mapNotNull null
            if (dto.codigo.isBlank()) return@mapNotNull null

            val lat = dto.latitude.takeUnless { it.isNaN() }
            val lon = dto.longitude.takeUnless { it.isNaN() }
            if (!ParseUtils.coordenadaValida(lat, lon)) return@mapNotNull null

            val ts = dto.dataHora.takeIf { it in 1_000_000_000_000L..4_102_444_800_000L }
                ?: 0L
            // Ping velho = veículo estacionado/garagem (o feed BRT mantém
            // posições antigas da frota parada) — não mostrar.
            if (agoraMs - ts > MAX_IDADE_PING_MS) return@mapNotNull null
            // Ignição desligada e parado: terminal ou garagem. Em 24/09/2026, 93%
            // dos BRT com sinal entre 10 e 60 min estavam assim.
            val velocidade = dto.velocidade.takeUnless { it.isNaN() } ?: 0.0
            if (dto.ignicao == 0 && velocidade < 3.0) return@mapNotNull null

            Veiculo(
                prefixo = dto.codigo,
                latitude = lat!!,
                longitude = lon!!,
                velocidadeKmh = dto.velocidade.takeUnless { it.isNaN() },
                timestampMs = ts,
                linhaCodigo = dto.linha.trim(),
                linhaNome = dto.trajeto.takeIf { it.isNotBlank() },
                sentido = dto.sentido.takeIf { it.isNotBlank() }?.lowercase(),
                fonte = Fonte.BRT,
                direcaoGraus = GeoUtils.rumoBrtInformado(dto.direcao)
            )
        }
    }

    /**
     * BRT pela API ITS (`modo=brt`), que substitui a `/gps/brt` desligada até 30/11/2026.
     * Mesmo envelope dos ônibus; a ITS não manda ignição nem `trajeto` (o nome vem do GTFS).
     * Linha "0" é carro sem serviço, e sinal com mais de [MAX_IDADE_PING_MS] é frota parada.
     *
     * @param linhas vazio = frota inteira.
     * @return null se nenhuma resposta tem o formato esperado.
     */
    fun parseItsVeiculos(corpos: List<String>, linhas: Set<String>, agoraMs: Long): List<Veiculo>? =
        SppoParser.parseItsVeiculos(corpos, linhas, agoraMs)?.mapNotNull { veiculo ->
            if (veiculo.linhaCodigo == "0" || agoraMs - veiculo.timestampMs > MAX_IDADE_PING_MS) return@mapNotNull null
            veiculo.copy(
                fonte = Fonte.BRT,
                sinalAtrasado = false,
                direcaoGraus = veiculo.direcaoGraus?.let { GeoUtils.rumoBrtInformado(it.toDouble()) }
            )
        }
}
