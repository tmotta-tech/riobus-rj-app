package br.com.riobusrj.util

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withRotation
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Marcadores desenhados em código (sem PNG por densidade).
 *
 * Rodada 3 (9b): cada ônibus é uma gota — um círculo com um dos quadrantes
 * trocado pelo canto do quadrado, girada para a ponta apontar o rumo. Contorno
 * branco e miolo branco. A gota nunca perde a ponta: parada ou com o dado
 * atrasado (o DETRO publica a cada poucos minutos), ela continua apontando o
 * último rumo conhecido. Sem conexão fica a 42%. Sem agrupamento e sem etiqueta: o código da linha
 * aparece no cartão do veículo e nos chips.
 *
 * O bitmap sai com a ponta para cima (rumo 0) e centrado no círculo; quem usa
 * aplica `rotation = rumo` com âncora (0,5; 0,5).
 */
object MarkerIcons {

    /** Tamanhos da gota em dp: cheio (zoom ≥ 14), afastado e tocado. */
    const val GOTA_DP = 18f
    const val GOTA_AFASTADA_DP = 13f
    const val GOTA_SELECIONADA_DP = 26f

    private const val CONTORNO_DP = 2f
    private const val CONTORNO_AFASTADA_DP = 1.5f
    private const val MIOLO_DP = 6f
    private const val MIOLO_SELECIONADA_DP = 9f
    private const val HALO_FATOR = 2.6f
    private const val ALFA_HALO = .24f
    private const val ALFA_CONGELADO = .42f

    /** Estados que mudam o desenho — cada combinação vira um bitmap no cache. */
    enum class Tamanho { AFASTADA, CHEIA, SELECIONADA }

    /**
     * @param congelado true sem conexão: posição antiga, tudo a 42%.
     */
    fun gota(
        corArgb: Int,
        density: Float = 1f,
        escuro: Boolean = false,
        tamanho: Tamanho = Tamanho.CHEIA,
        congelado: Boolean = false
    ): BitmapDescriptor {
        val ladoDp = when (tamanho) {
            Tamanho.AFASTADA -> GOTA_AFASTADA_DP
            Tamanho.CHEIA -> GOTA_DP
            Tamanho.SELECIONADA -> GOTA_SELECIONADA_DP
        }
        val contornoDp = if (tamanho == Tamanho.AFASTADA) CONTORNO_AFASTADA_DP else CONTORNO_DP
        val mioloDp = when (tamanho) {
            Tamanho.AFASTADA -> 0f
            Tamanho.CHEIA -> MIOLO_DP
            Tamanho.SELECIONADA -> MIOLO_SELECIONADA_DP
        }

        val r = ladoDp / 2f * density
        // A ponta fica a r·√2 do centro; o quadro cobre ponta, sombra e halo.
        val alcance = if (tamanho == Tamanho.SELECIONADA) r * HALO_FATOR else r * 1.42f + 5f * density
        val lado = ceil(alcance * 2f).toInt().coerceAtLeast(1)
        val bmp = createBitmap(lado, lado)
        val canvas = Canvas(bmp)
        val c = lado / 2f
        val alfa = if (congelado) ALFA_CONGELADO else 1f

        if (tamanho == Tamanho.SELECIONADA) {
            canvas.drawCircle(c, c, r * HALO_FATOR, preenchido(comAlfa(corArgb, ALFA_HALO * alfa)))
        }

        val externo = caminhoGota(c, r)
        val sombra = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = comAlfa(Color.WHITE, alfa)
            val corSombra = if (escuro) Color.argb(153, 0, 0, 0) else Color.argb(89, 26, 23, 20)
            setShadowLayer((if (escuro) 4f else 3f) * density / 2f, 0f, 1f * density, comAlfa(corSombra, alfa))
        }
        canvas.withRotation(135f, c, c) {
            // Canto do quadrado (inferior esquerdo) → para cima: gira 135°.
            canvas.drawPath(externo, sombra)
            if (!escuro) {
                // Fio de 1 dp por fora do branco: separa a gota do mapa claro.
                val fio = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 1f * density
                    color = comAlfa(Color.argb(71, 26, 23, 20), alfa)
                }
                canvas.drawPath(caminhoGota(c, r + .5f * density), fio)
            }
            canvas.drawPath(caminhoGota(c, r - contornoDp * density), preenchido(comAlfa(corArgb, alfa)))
        }

        if (mioloDp > 0f) {
            canvas.drawCircle(c, c, mioloDp / 2f * density, preenchido(comAlfa(Color.WHITE, alfa)))
        }
        return BitmapDescriptorFactory.fromBitmap(bmp)
    }

    /** Placa do lugar marcado (aviso de chegada do DETRO), em dp. */
    private const val PLACA_DP = 22f
    private const val PLACA_RAIO_DP = 6f
    private const val PLACA_BORDA_DP = 2f
    private const val HASTE_ALTURA_DP = 7f
    private const val HASTE_LARGURA_DP = 2.5f

    /** Bitmap da placa e a âncora vertical (fração da altura) que cai na base da haste. */
    class Pino(val icone: BitmapDescriptor, val ancoraY: Float)

    /**
     * O lugar onde a pessoa vai embarcar: uma placa de ponto de ônibus na cor
     * da linha, com borda branca e sombra como as gotas, ícone de ônibus em
     * branco e uma haste cuja base marca o lugar exato. Forma própria de
     * propósito — um alfinete com ponta se confundia com a gota de um ônibus
     * indo para o sul.
     */
    fun pino(corArgb: Int, density: Float = 1f, escuro: Boolean = false): Pino {
        val lado = PLACA_DP * density
        val raio = PLACA_RAIO_DP * density
        val borda = PLACA_BORDA_DP * density
        val hasteAltura = HASTE_ALTURA_DP * density
        val hasteLargura = HASTE_LARGURA_DP * density
        val margem = 5f * density
        val largura = ceil(lado + 2f * (borda + margem)).toInt()
        val altura = ceil(margem + borda + lado + hasteAltura + margem).toInt()
        val bmp = createBitmap(largura, altura)
        val canvas = Canvas(bmp)
        val cx = largura / 2f
        val topo = margem + borda
        val base = topo + lado + hasteAltura

        fun forma(expandir: Float) = Path().apply {
            addRoundRect(
                RectF(cx - lado / 2f - expandir, topo - expandir, cx + lado / 2f + expandir, topo + lado + expandir),
                raio + expandir, raio + expandir, Path.Direction.CW
            )
            addRect(
                cx - hasteLargura / 2f - expandir * .6f, topo + lado,
                cx + hasteLargura / 2f + expandir * .6f, base, Path.Direction.CW
            )
        }

        val sombra = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
            val corSombra = if (escuro) Color.argb(153, 0, 0, 0) else Color.argb(89, 26, 23, 20)
            setShadowLayer((if (escuro) 4f else 3f) * density / 2f, 0f, 1f * density, corSombra)
        }
        canvas.drawPath(forma(borda), sombra)
        if (!escuro) {
            val fio = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1f * density
                color = Color.argb(71, 26, 23, 20)
            }
            canvas.drawPath(forma(borda + .5f * density), fio)
        }
        canvas.drawPath(forma(0f), preenchido(corArgb))

        // Ônibus de frente, em branco: carroceria, para-brisa na cor e duas rodas.
        val w = 11f * density
        val h = 12f * density
        val x0 = cx - w / 2f
        val y0 = topo + (lado - h) / 2f
        val branco = preenchido(Color.WHITE)
        canvas.drawRoundRect(RectF(x0, y0, x0 + w, y0 + h * .82f), 2.5f * density, 2.5f * density, branco)
        canvas.drawRect(x0 + 1.5f * density, y0 + 1.8f * density, x0 + w - 1.5f * density, y0 + h * .45f, preenchido(corArgb))
        val roda = 1.3f * density
        for (x in floatArrayOf(x0 + 2.3f * density, x0 + w - 2.3f * density)) {
            canvas.drawCircle(x, y0 + h * .82f + roda * .8f, roda, branco)
        }
        return Pino(BitmapDescriptorFactory.fromBitmap(bmp), base / altura)
    }

    /**
     * Gota de raio [r] centrada em ([cx], [cy]) com a ponta no canto inferior
     * esquerdo: arco de 270° e dois segmentos retos até o canto.
     */
    fun caminhoGota(cx: Float, cy: Float, r: Float): Path = Path().apply {
        moveTo(cx - r, cy + r)
        lineTo(cx, cy + r)
        arcTo(RectF(cx - r, cy - r, cx + r, cy + r), 90f, -270f, false)
        close()
    }

    private fun caminhoGota(c: Float, r: Float) = caminhoGota(c, c, r)

    private fun preenchido(cor: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = cor
    }

    private fun comAlfa(cor: Int, alfa: Float): Int = Color.argb(
        (Color.alpha(cor) * alfa).roundToInt().coerceIn(0, 255),
        Color.red(cor), Color.green(cor), Color.blue(cor)
    )
}
