package br.com.riobusrj.util

import android.graphics.Color
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada
/** Cor de marcação compartilhada entre chips, cartões e marcadores do mapa. */
object CoresLinha {

    private const val HUE_BASE = 25f
    private const val HUE_STEP = 120f
    private const val HUE_TURN_STEP = 40f
    private const val SATURATION = .55f
    private const val LIGHT_VALUE = .80f
    private const val DARK_VALUE = .88f

    /** Mantida para dados/consumidores antigos que não renderizam uma seleção. */
    fun hue(fonte: Fonte, linhaCodigo: String): Float {
        return hueDaChave("${fonte.name}:${linhaCodigo.trim().uppercase()}")
    }

    /** Cor antiga por código, útil para veículos que chegaram sem a ordem da UI. */
    fun hueDaSelecao(sel: LinhaSelecionada): Float? = when (sel) {
        is LinhaSelecionada.Sppo -> hue(Fonte.SPPO, sel.codigo)
        is LinhaSelecionada.Brt -> sel.codigo?.let { hue(Fonte.BRT, it) }
    }

    /** A ordem da lista acompanhada é a identidade visual desta sessão. */
    fun hueDaSelecao(sel: LinhaSelecionada, indice: Int): Float =
        if (indice >= 0) hueDoIndice(indice)
        else hueDaSelecao(sel) ?: hue(Fonte.BRT, "*")

    fun hueDoIndice(indice: Int): Float {
        val seguro = indice.coerceAtLeast(0)
        return (HUE_BASE + (seguro % 3) * HUE_STEP + (seguro / 3) * HUE_TURN_STEP) % 360f
    }

    fun hsvDaSelecao(sel: LinhaSelecionada, indice: Int, escuro: Boolean): FloatArray =
        floatArrayOf(hueDaSelecao(sel, indice), SATURATION, if (escuro) DARK_VALUE else LIGHT_VALUE)

    fun argb(hue: Float, escuro: Boolean = false): Int =
        Color.HSVToColor(floatArrayOf(hue, SATURATION, if (escuro) DARK_VALUE else LIGHT_VALUE))

    fun argbDaSelecao(sel: LinhaSelecionada, indice: Int, escuro: Boolean = false): Int =
        Color.HSVToColor(hsvDaSelecao(sel, indice, escuro))

    fun textoSobre(corArgb: Int): Int {
        val r = Color.red(corArgb) / 255f
        val g = Color.green(corArgb) / 255f
        val b = Color.blue(corArgb) / 255f
        return if ((r * .299f + g * .587f + b * .114f) > .58f) Color.rgb(34, 18, 2)
        else Color.rgb(240, 238, 252)
    }

    private fun hueDaChave(chave: String): Float {
        val hash = chave.fold(0) { acc, c -> 31 * acc + c.code }
        return ((hash.toLong() and 0x7fffffff) % 360L).toFloat()
    }
}
