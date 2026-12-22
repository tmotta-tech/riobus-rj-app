package br.com.riobusrj.util

import android.graphics.Color
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada
/** Cor de marcação compartilhada entre chips, cartões e marcadores do mapa. */
object CoresLinha {

    /**
     * Um matiz por posição na lista acompanhada (limite de 10). Escolhidos à
     * mão por família de cor, não por fórmula: a antiga (25 + 120·i + 40·volta)
     * repetia o verde na 2ª e na 10ª linha e punha 105° ao lado de 145°. As
     * seis primeiras são as famílias mais distantes entre si (laranja, verde,
     * violeta, amarelo, ciano, magenta); as quatro seguintes preenchem os vãos.
     */
    private val HUES = floatArrayOf(25f, 145f, 265f, 60f, 195f, 310f, 95f, 228f, 345f, 170f)
    /**
     * Paleta saturada da rodada 3: a gota do mapa é pequena, então a cor
     * precisa carregar a identidade sozinha. Chips e badges usam a mesma.
     */
    private const val LIGHT_SATURATION = .88f
    private const val LIGHT_VALUE = .94f
    private const val DARK_SATURATION = .78f
    private const val DARK_VALUE = 1f

    private const val TEXTO_ESCURO = 0xFF1A1714.toInt()
    private const val TEXTO_CLARO = Color.WHITE

    /** Mantida para dados/consumidores antigos que não renderizam uma seleção. */
    fun hue(fonte: Fonte, linhaCodigo: String): Float {
        return hueDaChave("${fonte.name}:${linhaCodigo.trim().uppercase()}")
    }

    /** Cor antiga por código, útil para veículos que chegaram sem a ordem da UI. */
    fun hueDaSelecao(sel: LinhaSelecionada): Float? = when (sel) {
        is LinhaSelecionada.Detro -> hue(Fonte.DETRO, sel.codigo)
        is LinhaSelecionada.Sppo -> hue(Fonte.SPPO, sel.codigo)
        is LinhaSelecionada.Brt -> sel.codigo?.let { hue(Fonte.BRT, it) }
    }

    /** A ordem da lista acompanhada é a identidade visual desta sessão. */
    fun hueDaSelecao(sel: LinhaSelecionada, indice: Int): Float =
        if (indice >= 0) hueDoIndice(indice)
        else hueDaSelecao(sel) ?: hue(Fonte.BRT, "*")

    fun hueDoIndice(indice: Int): Float {
        val seguro = indice.coerceAtLeast(0)
        return HUES[seguro % HUES.size]
    }

    fun hsvDaSelecao(sel: LinhaSelecionada, indice: Int, escuro: Boolean): FloatArray =
        hsv(hueDaSelecao(sel, indice), escuro)

    fun argb(hue: Float, escuro: Boolean = false): Int = Color.HSVToColor(hsv(hue, escuro))

    private fun hsv(hue: Float, escuro: Boolean) =
        if (escuro) floatArrayOf(hue, DARK_SATURATION, DARK_VALUE)
        else floatArrayOf(hue, LIGHT_SATURATION, LIGHT_VALUE)

    fun argbDaSelecao(sel: LinhaSelecionada, indice: Int, escuro: Boolean = false): Int =
        Color.HSVToColor(hsvDaSelecao(sel, indice, escuro))

    /**
     * Tinta de maior contraste (WCAG) sobre a cor: violeta e azul pedem branco,
     * o resto da paleta saturada pede o quase-preto do app.
     */
    fun textoSobre(corArgb: Int): Int {
        val fundo = luminancia(corArgb)
        val comEscuro = (fundo + .05) / (luminancia(TEXTO_ESCURO) + .05)
        val comClaro = 1.05 / (fundo + .05)
        return if (comEscuro >= comClaro) TEXTO_ESCURO else TEXTO_CLARO
    }

    private fun luminancia(cor: Int): Double {
        fun canal(v: Int): Double {
            val c = v / 255.0
            return if (c <= .03928) c / 12.92 else Math.pow((c + .055) / 1.055, 2.4)
        }
        return .2126 * canal(Color.red(cor)) + .7152 * canal(Color.green(cor)) + .0722 * canal(Color.blue(cor))
    }

    private fun hueDaChave(chave: String): Float {
        val hash = chave.fold(0) { acc, c -> 31 * acc + c.code }
        return ((hash.toLong() and 0x7fffffff) % 360L).toFloat()
    }
}
