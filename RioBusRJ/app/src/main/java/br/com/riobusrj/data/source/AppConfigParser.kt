package br.com.riobusrj.data.source

import br.com.riobusrj.data.model.AppConfigRemota
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.FuncoesRemotas
import br.com.riobusrj.data.network.ParseUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

/** Valida o contrato operacional remoto antes que ele influencie o app. */
object AppConfigParser {
    @Serializable
    private data class FontesDto(
        val sppo: Boolean = true,
        val brt: Boolean = true,
        val detro: Boolean = true
    )

    @Serializable
    private data class FuncoesDto(
        val projecaoTracado: Boolean = true
    )

    @Serializable
    private data class Resposta(
        val schemaVersion: Int = 0,
        val recommendedPollingSeconds: Int = 15,
        val gtfsMaxAgeDays: Long = 30,
        val sources: FontesDto = FontesDto(),
        val minVersionCode: Int = 0,
        val features: FuncoesDto = FuncoesDto(),
        val message: String? = null
    )

    fun parse(raw: String): AppConfigRemota? {
        val resposta = try {
            ParseUtils.json.decodeFromString<Resposta>(raw)
        } catch (_: Exception) {
            return null
        }
        if (resposta.schemaVersion != 1) return null
        val fontes = buildSet {
            if (resposta.sources.sppo) add(Fonte.SPPO)
            if (resposta.sources.brt) add(Fonte.BRT)
            if (resposta.sources.detro) add(Fonte.DETRO)
        }
        return AppConfigRemota(
            intervaloMinimoSegundos = resposta.recommendedPollingSeconds.coerceIn(15, 60),
            gtfsMaxAgeDias = resposta.gtfsMaxAgeDays.coerceIn(1, 90),
            fontesHabilitadas = fontes,
            mensagem = resposta.message?.trim()?.take(160)?.takeIf(String::isNotEmpty),
            versaoMinima = resposta.minVersionCode.coerceAtLeast(0),
            funcoes = FuncoesRemotas(projecaoTracado = resposta.features.projecaoTracado)
        )
    }

    /**
     * A configuração no mesmo formato do `/config`, para guardar a última boa
     * e reaplicar na próxima abertura (ver [parse]). A mensagem fica de fora:
     * aviso operacional velho engana mais do que ajuda.
     */
    fun paraJson(config: AppConfigRemota): String = ParseUtils.json.encodeToString(
        Resposta(
            schemaVersion = 1,
            recommendedPollingSeconds = config.intervaloMinimoSegundos,
            gtfsMaxAgeDays = config.gtfsMaxAgeDias,
            sources = FontesDto(
                sppo = Fonte.SPPO in config.fontesHabilitadas,
                brt = Fonte.BRT in config.fontesHabilitadas,
                detro = Fonte.DETRO in config.fontesHabilitadas
            ),
            minVersionCode = config.versaoMinima,
            features = FuncoesDto(projecaoTracado = config.funcoes.projecaoTracado)
        )
    )
}
