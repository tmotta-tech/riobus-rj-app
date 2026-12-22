package br.com.riobusrj.ui

import android.content.Context
import br.com.riobusrj.R

/**
 * Mensagem para o usuário, como DADO e não como texto pronto.
 *
 * O `MainViewModel` e o `FrotaStateReducer` montavam frases em português
 * direto no estado ("Você pode acompanhar até 10 linhas por vez"). Isso fazia
 * do ViewModel uma camada de apresentação: impossível traduzir, e impossível
 * revisar a redação sem mexer em lógica. Aqui eles só dizem O QUE aconteceu; a
 * camada Compose decide como isso se lê.
 *
 * [mensagemOperacional] continua sendo `String` de propósito — aquele texto vem
 * pronto do servidor e não tem chave de tradução local.
 */
sealed interface MensagemUi {

    /** Limite de linhas acompanhadas em simultâneo. */
    data object LimiteLinhas : MensagemUi

    /** Alguma fonte falhou; o próximo ciclo tenta de novo. */
    data object FalhaEmUmaFonte : MensagemUi

    data class CatalogoAtualizado(val linhas: Int) : MensagemUi

    /** Checagem condicional respondeu 304: o feed já era o mais novo aprovado, nada foi baixado. */
    data object CatalogoJaAtualizado : MensagemUi

    /** [motivo] vem da exceção de rede; nulo quando não há detalhe útil. */
    data class FalhaCatalogo(val motivo: String?) : MensagemUi



    /** DETRO não tem paradas nem horários no GTFS. */
    data object GuiaIndisponivel : MensagemUi

    data class OnibusChegando(
        val linhaCodigo: String,
        val parada: String,
        /** Mantém eventos distintos mesmo quando o texto visível coincide. */
        val alertaId: String = "",
        /** Minutos até o ponto pelo percurso; null quando não deu para calcular. */
        val minutos: Int? = null
    ) : MensagemUi
}

/**
 * Resolve a mensagem no idioma do aparelho.
 *
 * Recebe [Context] em vez de ser `@Composable` para servir também dentro de
 * `LaunchedEffect`, que é de onde as Snackbars são disparadas.
 */
internal fun MensagemUi.texto(context: Context): String = when (this) {
    MensagemUi.LimiteLinhas -> context.resources.getQuantityString(
        R.plurals.msg_limite_linhas, LIMITE_LINHAS_ACOMPANHADAS, LIMITE_LINHAS_ACOMPANHADAS
    )
    MensagemUi.FalhaEmUmaFonte -> context.getString(R.string.msg_falha_fonte)
    is MensagemUi.CatalogoAtualizado ->
        context.resources.getQuantityString(R.plurals.msg_catalogo_atualizado, linhas, linhas)
    MensagemUi.CatalogoJaAtualizado -> context.getString(R.string.msg_catalogo_ja_atualizado)
    is MensagemUi.FalhaCatalogo ->
        context.getString(
            R.string.msg_falha_catalogo,
            motivo ?: context.getString(R.string.msg_falha_catalogo_motivo_padrao)
        )
    MensagemUi.GuiaIndisponivel -> context.getString(R.string.msg_guia_indisponivel)
    is MensagemUi.OnibusChegando -> textoChegada(context, linhaCodigo, parada, minutos)
}

/** Teto de linhas acompanhadas ao mesmo tempo. */
internal const val LIMITE_LINHAS_ACOMPANHADAS = 10

/** Linhas guardadas no grupo Favoritas do seletor. */
internal const val MAX_FAVORITAS = 8

/** "Perto de você": linhas com parada a até 500 m, no máximo seis. */
internal const val RAIO_PERTO_METROS = 500.0
internal const val MAX_LINHAS_PERTO = 6

/** Texto do aviso de chegada — o mesmo na Snackbar e na notificação. */
internal fun textoChegada(context: Context, linhaCodigo: String, parada: String, minutos: Int?): String {
    // Lugar marcado sem nome de rua (DETRO): "Local marcado".
    val lugar = parada.ifBlank { context.getString(R.string.local_marcado) }
    return if (minutos != null) {
        context.getString(R.string.msg_onibus_chegando_min, linhaCodigo, lugar, minutos)
    } else {
        context.getString(R.string.msg_onibus_chegando, linhaCodigo, lugar)
    }
}
