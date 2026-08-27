package br.com.riobusrj.util

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import kotlin.math.roundToInt

/**
 * Marcadores desenhados em código (sem PNG por densidade).
 *
 * A seta é o centro do redesenho: comunica **direção** (gira com o rumo) e
 * **atividade** (rastro quando anda, disco quando parado, esmaecida quando a
 * posição está congelada por falta de rede). A geometria vem do protótipo —
 * polígono `50% 0 · 100% 100% · 50% 76% · 0 100%` num quadro de 52 dp, com a
 * seta acima do centro de rotação e o rastro abaixo.
 */
object MarkerIcons {

    /** Lado do quadro em dp. O marcador selecionado usa o quadro ampliado. */
    const val QUADRO_DP = 52
    const val QUADRO_SELECIONADO_DP = 76

    // Frações do quadro — iguais nos dois tamanhos, medidas no protótipo.
    private const val SETA_LARGURA = 24f / 52f
    private const val SETA_ALTURA = 28f / 52f
    private const val SETA_TOPO = 4f / 52f
    private const val RASTRO1_Y = 37f / 52f
    private const val RASTRO1_R = 3f / 52f
    private const val RASTRO2_Y = 46f / 52f
    private const val RASTRO2_R = 2f / 52f
    private const val DISCO_R = 18f / 52f

    private const val ALFA_RASTRO1 = .45f
    private const val ALFA_RASTRO2 = .20f
    private const val ALFA_CONGELADO = .42f
    private const val ALFA_DISCO_CLARO = .16f
    private const val ALFA_DISCO_ESCURO = .22f

    /**
     * @param movel false quando o veículo está parado (velocidade 0 ou sem
     *   movimento há mais de 5 min): troca o rastro pelo disco de presença.
     * @param congelado true sem conexão: posição antiga, sem rastro nem disco.
     */
    fun seta(
        corArgb: Int,
        density: Float = 1f,
        escuro: Boolean = false,
        selecionado: Boolean = false,
        movel: Boolean = true,
        congelado: Boolean = false
    ): BitmapDescriptor {
        val ladoDp = if (selecionado) QUADRO_SELECIONADO_DP else QUADRO_DP
        val lado = (ladoDp * density).roundToInt().coerceAtLeast(1)
        val bmp = createBitmap(lado, lado)
        val canvas = Canvas(bmp)
        val s = lado.toFloat()
        val cx = s / 2f
        val alfa = if (congelado) ALFA_CONGELADO else 1f

        val corSemAlfa = Color.rgb(Color.red(corArgb), Color.green(corArgb), Color.blue(corArgb))
        fun corCom(opacidade: Float) = Color.argb(
            (255 * opacidade * alfa).roundToInt().coerceIn(0, 255),
            Color.red(corArgb), Color.green(corArgb), Color.blue(corArgb)
        )

        val setaLargura = s * SETA_LARGURA
        val setaAltura = s * SETA_ALTURA
        val setaTopo = s * SETA_TOPO
        val setaCentroY = setaTopo + setaAltura / 2f

        if (!congelado) {
            if (movel) {
                // Rastro: de onde o veículo veio. Sempre abaixo da seta, então
                // a rotação do marcador o joga para trás do rumo.
                canvas.drawCircle(cx, s * RASTRO1_Y, s * RASTRO1_R, preenchido(corCom(ALFA_RASTRO1)))
                canvas.drawCircle(cx, s * RASTRO2_Y, s * RASTRO2_R, preenchido(corCom(ALFA_RASTRO2)))
            } else {
                val opacidade = if (escuro) ALFA_DISCO_ESCURO else ALFA_DISCO_CLARO
                canvas.drawCircle(cx, setaCentroY, s * DISCO_R, preenchido(corCom(opacidade)))
            }
        }

        val caminho = caminhoSeta(cx, setaTopo, setaLargura, setaAltura)
        val corContorno = if (escuro) Color.rgb(16, 24, 32) else Color.WHITE
        val corSombra = if (escuro) Color.argb(153, 0, 0, 0) else Color.argb(89, 26, 23, 20)

        // Sombra projetada (0 2 3 no claro / 0 2 5 no escuro) desenhada pelo
        // contorno, para não escurecer a área preenchida.
        val sombra = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.8f * density
            strokeJoin = Paint.Join.ROUND
            color = Color.TRANSPARENT
            setShadowLayer(
                (if (escuro) 5f else 3f) * density,
                0f, 2f * density, aplicarAlfa(corSombra, alfa)
            )
        }
        canvas.drawPath(caminho, sombra)

        // Dois traços de brilho: separam a seta do mapa em qualquer fundo.
        val brilho = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.6f * density
            strokeJoin = Paint.Join.ROUND
            color = aplicarAlfa(corContorno, alfa)
            maskFilter = BlurMaskFilter(1.2f * density, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawPath(caminho, brilho)

        val contorno = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.8f * density
            strokeJoin = Paint.Join.ROUND
            color = aplicarAlfa(corContorno, alfa)
        }
        canvas.drawPath(caminho, contorno)
        canvas.drawPath(caminho, preenchido(aplicarAlfa(corSemAlfa, alfa)))
        return BitmapDescriptorFactory.fromBitmap(bmp)
    }

    /**
     * Etiqueta com o código da linha ao lado do ônibus (opção "Mostrar nomes
     * das linhas"). Vai num marcador próprio, sem `flat`, para não girar junto
     * com a seta.
     */
    fun rotulo(
        texto: String,
        corArgb: Int,
        corTextoArgb: Int,
        density: Float = 1f
    ): BitmapDescriptor {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = 11f * density
            color = corTextoArgb
        }
        val limites = Rect()
        paint.getTextBounds(texto, 0, texto.length, limites)
        val padH = 6f * density
        val padV = 3f * density
        val largura = (limites.width() + padH * 2).roundToInt().coerceAtLeast(1)
        val altura = (limites.height() + padV * 2).roundToInt().coerceAtLeast(1)
        val bmp = createBitmap(largura, altura)
        val canvas = Canvas(bmp)
        val raio = 5f * density
        canvas.drawRoundRect(
            RectF(0f, 0f, largura.toFloat(), altura.toFloat()), raio, raio,
            preenchido(corArgb)
        )
        canvas.drawText(texto, padH - limites.left, padV - limites.top, paint)
        return BitmapDescriptorFactory.fromBitmap(bmp)
    }

    private fun caminhoSeta(cx: Float, topo: Float, largura: Float, altura: Float) = Path().apply {
        val esquerda = cx - largura / 2f
        moveTo(cx, topo)
        lineTo(esquerda + largura, topo + altura)
        lineTo(cx, topo + altura * .76f)
        lineTo(esquerda, topo + altura)
        close()
    }

    private fun preenchido(cor: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = cor
    }

    private fun aplicarAlfa(cor: Int, alfa: Float): Int = Color.argb(
        (Color.alpha(cor) * alfa).roundToInt().coerceIn(0, 255),
        Color.red(cor), Color.green(cor), Color.blue(cor)
    )
}
