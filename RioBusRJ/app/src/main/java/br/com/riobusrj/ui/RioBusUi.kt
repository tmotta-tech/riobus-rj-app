package br.com.riobusrj.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import br.com.riobusrj.ui.theme.LocalReducedMotion
import br.com.riobusrj.ui.theme.LocalRioBusTokens
import br.com.riobusrj.ui.theme.RioBusType

/**
 * Peças compartilhadas pelas telas do redesenho. Cada uma corresponde a um
 * elemento nomeado no handoff, com as medidas exatas — as telas compõem estas
 * peças em vez de repetir cores, raios e espaçamentos.
 */

/** Raios do handoff, nomeados pelo elemento que os usa. */
object RioBusShape {
    val badgePequeno = RoundedCornerShape(7.dp)
    val badgeLista = RoundedCornerShape(9.dp)
    val botaoPequeno = RoundedCornerShape(10.dp)
    val chip = RoundedCornerShape(10.dp)
    val iconeQuadrado = RoundedCornerShape(11.dp)
    val badgeCartao = RoundedCornerShape(12.dp)
    val badgeDetalhe = RoundedCornerShape(13.dp)
    val cartao = RoundedCornerShape(14.dp)
    val cartaoMedio = RoundedCornerShape(16.dp)
    val cartaoGrande = RoundedCornerShape(18.dp)
    val cartaoEstado = RoundedCornerShape(20.dp)
    val folha = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
}

/** Espessura padrão de borda de cartão no handoff. */
val BordaCartao: Dp = 1.5.dp

/** Mínimo Material para qualquer alvo acionável, independente do desenho visual. */
internal const val TOUCH_TARGET_MIN_DP = 48

/**
 * Cartão do handoff: superfície `card`, borda de 1,5 dp e raio configurável.
 * `corBorda` cobre o caso do item selecionado, que recebe a cor da linha.
 */
@Composable
fun CartaoRioBus(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RioBusShape.cartao,
    cor: Color = LocalRioBusTokens.current.card,
    corBorda: Color = LocalRioBusTokens.current.border,
    elevacao: Dp = 0.dp,
    conteudo: @Composable () -> Unit
) {
    Surface(
        color = cor,
        shape = shape,
        border = BorderStroke(BordaCartao, corBorda),
        shadowElevation = elevacao,
        modifier = modifier,
        content = conteudo
    )
}

/**
 * Badge do código da linha. O tamanho do texto e a altura variam pelo lugar
 * (chip do cabeçalho, cartão do mapa, folha de detalhe, item da lista), por
 * isso são parâmetros — mas a regra "cor da linha + texto legível sobre ela"
 * mora aqui.
 */
@Composable
fun LinhaBadge(
    texto: String,
    cor: Color,
    corTexto: Color,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RioBusShape.badgePequeno,
    estilo: androidx.compose.ui.text.TextStyle = RioBusType.badgeChip,
    larguraMinima: Dp = 46.dp,
    altura: Dp = 26.dp,
    operadora: String? = null,
    corOperadora: Color = corTexto.copy(alpha = .72f)
) {
    Surface(color = cor, shape = shape, modifier = modifier) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .defaultMinSize(minWidth = larguraMinima, minHeight = altura)
                .padding(horizontal = 8.dp, vertical = if (operadora == null) 0.dp else 8.dp)
        ) {
            Text(texto, color = corTexto, style = estilo, maxLines = 1)
            if (operadora != null) {
                Text(operadora, color = corOperadora, style = RioBusType.badgeOperadora, maxLines = 1)
            }
        }
    }
}

/**
 * Botão principal de 52 dp: fundo `ink` no claro, `#F4F1EB` no escuro.
 * Usa Surface em vez de Button porque o handoff pede altura e raio fixos e
 * nenhum dos paddings internos do Material.
 */
@Composable
fun BotaoPrimario(
    texto: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icone: ImageVector? = null,
    altura: Dp = 52.dp,
    cor: Color = LocalRioBusTokens.current.botaoPrimario,
    corTexto: Color = LocalRioBusTokens.current.onBotaoPrimario,
    habilitado: Boolean = true
) {
    Surface(
        color = if (habilitado) cor else cor.copy(alpha = .45f),
        shape = RioBusShape.cartao,
        onClick = onClick,
        enabled = habilitado,
        modifier = modifier.height(altura)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxHeight().padding(horizontal = 16.dp)
        ) {
            if (icone != null) {
                Icon(icone, null, tint = corTexto, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(texto, color = corTexto, style = RioBusType.botao, maxLines = 1)
        }
    }
}

/** Botão compacto visualmente discreto, mas com alvo mínimo Material de 48 dp. */
@Composable
fun BotaoCompacto(
    texto: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icone: ImageVector? = null,
    cor: Color = LocalRioBusTokens.current.botaoPrimario,
    corTexto: Color = LocalRioBusTokens.current.onBotaoPrimario,
    habilitado: Boolean = true
) {
    Surface(
        color = if (habilitado) cor else cor.copy(alpha = .45f),
        shape = RioBusShape.botaoPequeno,
        onClick = onClick,
        enabled = habilitado,
        modifier = modifier.heightIn(min = TOUCH_TARGET_MIN_DP.dp)
    ) {
        // A Surface ja repassa os 48 dp minimos ao conteudo; fillMaxHeight aqui
        // esticaria o botao ate a altura livre do pai.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            if (icone != null) {
                Icon(icone, null, tint = corTexto, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(texto, color = corTexto, style = RioBusType.botaoPequeno, maxLines = 1)
        }
    }
}

/** Botão-ícone em cartão com borda e alvo mínimo Material de 48 dp. */
@Composable
fun BotaoIconeCartao(
    icone: ImageVector,
    descricao: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    lado: Dp = 36.dp,
    shape: RoundedCornerShape = RioBusShape.iconeQuadrado,
    tint: Color = LocalRioBusTokens.current.textSecondary
) {
    Surface(
        color = LocalRioBusTokens.current.card,
        shape = shape,
        border = BorderStroke(BordaCartao, LocalRioBusTokens.current.border),
        onClick = onClick,
        modifier = modifier
            .sizeIn(
                minWidth = lado.coerceAtLeast(TOUCH_TARGET_MIN_DP.dp),
                minHeight = lado.coerceAtLeast(TOUCH_TARGET_MIN_DP.dp)
            )
            .semantics { contentDescription = descricao }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icone, null, tint = tint, modifier = Modifier.size(lado * .53f))
        }
    }
}

/** Rótulo de métrica: 9 sp, .12em, maiúsculas, em `textMuted`. */
@Composable
fun RotuloMetrica(texto: String, modifier: Modifier = Modifier, cor: Color = LocalRioBusTokens.current.textMuted) {
    Text(texto, style = RioBusType.rotuloMetrica, color = cor, maxLines = 1, modifier = modifier)
}

/**
 * Valor numérico com unidade menor ao lado, alinhados pela linha de base —
 * "34 km/h", "1,4 km", "2 s atrás".
 */
@Composable
fun ValorMetrica(
    valor: String,
    modifier: Modifier = Modifier,
    unidade: String? = null,
    estilo: androidx.compose.ui.text.TextStyle = RioBusType.valorMetrica,
    estiloUnidade: androidx.compose.ui.text.TextStyle = RioBusType.unidade,
    cor: Color = LocalRioBusTokens.current.ink,
    corUnidade: Color = LocalRioBusTokens.current.textSecondary,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(verticalAlignment = Alignment.Bottom, modifier = modifier) {
        Text(valor, style = estilo, color = cor, maxLines = 1)
        if (unidade != null) {
            Spacer(Modifier.width(5.dp))
            Text(
                unidade, style = estiloUnidade, color = corUnidade, maxLines = 1,
                modifier = Modifier.padding(bottom = 2.dp)
            )
        }
        if (trailing != null) {
            Spacer(Modifier.width(5.dp))
            Box(Modifier.padding(bottom = 2.dp)) { trailing() }
        }
    }
}

/** Ponto de 8 dp com halo de 4 dp — o "ao vivo" do cabeçalho. */
@Composable
fun PontoEstado(cor: Color, modifier: Modifier = Modifier, comHalo: Boolean = true) {
    Box(
        modifier
            .size(16.dp)
            .drawBehind {
                if (comHalo) drawCircle(color = cor.copy(alpha = .22f), radius = 8.dp.toPx())
                drawCircle(color = cor, radius = 4.dp.toPx())
            }
    )
}

/** Anel de 14 dp girando — o estado "BUSCANDO" do cabeçalho. */
@Composable
fun AnelBuscando(cor: Color, corTrilha: Color, modifier: Modifier = Modifier) {
    val reduz = LocalReducedMotion.current
    val transicao = rememberInfiniteTransition(label = "buscando")
    val angulo by transicao.animateFloat(
        initialValue = 0f,
        targetValue = if (reduz) 0f else 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "giro"
    )
    Box(
        modifier
            .size(14.dp)
            .rotate(angulo)
            .drawBehind {
                val traco = 2.5.dp.toPx()
                val raio = (size.minDimension - traco) / 2f
                drawCircle(color = corTrilha, radius = raio, style = Stroke(traco))
                drawArc(
                    color = cor,
                    startAngle = -90f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(traco / 2f, traco / 2f),
                    size = Size(size.width - traco, size.height - traco),
                    style = Stroke(traco, cap = StrokeCap.Round)
                )
            }
    )
}

/**
 * Barra de 26 × 8 com opacidade pulsando — o chip de uma linha cujos veículos
 * ainda não chegaram.
 */
@Composable
fun BarraShimmer(cor: Color, modifier: Modifier = Modifier) {
    val reduz = LocalReducedMotion.current
    val transicao = rememberInfiniteTransition(label = "shimmer")
    val opacidade by transicao.animateFloat(
        initialValue = .35f,
        targetValue = if (reduz) .35f else .75f,
        animationSpec = infiniteRepeatable(tween(700), repeatMode = RepeatMode.Reverse),
        label = "opacidade"
    )
    Box(
        modifier
            .size(width = 26.dp, height = 8.dp)
            .background(cor.copy(alpha = opacidade), RoundedCornerShape(4.dp))
    )
}

/**
 * A gota do marcador (9b) desenhada em Compose — o indicador de cor da linha
 * fora do mapa: fichas do seletor, cartão de primeiro uso, detalhe do veículo.
 * Mesma geometria de `MarkerIcons.caminhoGota`: contorno branco, miolo branco
 * e a ponta apontando [rumoGraus].
 */
@Composable
fun Gota(
    cor: Color,
    modifier: Modifier = Modifier,
    lado: Dp = 13.dp,
    rumoGraus: Float = 0f,
    contorno: Dp = 2.dp,
    miolo: Dp = 3.dp,
    fio: Color = Color.Transparent
) {
    Box(
        modifier
            .size(lado)
            .drawBehind {
                val r = size.minDimension / 2f
                val c = Offset(size.width / 2f, size.height / 2f)
                val traco = contorno.toPx()
                rotate(rumoGraus + 135f, c) {
                    if (fio != Color.Transparent) {
                        drawPath(caminhoGota(c, r + 1.dp.toPx()), fio)
                    }
                    drawPath(caminhoGota(c, r), Color.White)
                    drawPath(caminhoGota(c, r - traco), cor)
                }
                if (miolo > 0.dp) drawCircle(Color.White, radius = miolo.toPx() / 2f, center = c)
            }
    )
}

/** Círculo de raio [r] com o quadrante inferior esquerdo trocado pelo canto do quadrado. */
internal fun caminhoGota(c: Offset, r: Float): Path = Path().apply {
    moveTo(c.x - r, c.y + r)
    lineTo(c.x, c.y + r)
    arcTo(
        androidx.compose.ui.geometry.Rect(c.x - r, c.y - r, c.x + r, c.y + r),
        startAngleDegrees = 90f,
        sweepAngleDegrees = -270f,
        forceMoveTo = false
    )
    close()
}

/** Alça de 34 × 4 no topo das folhas inferiores. */
@Composable
fun AlcaFolha(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(width = 34.dp, height = 4.dp)
                .background(LocalRioBusTokens.current.ink.copy(alpha = .2f), CircleShape)
        )
    }
}

/**
 * Cabeçalho de grupo da lista: rótulo de 10 sp com régua de 1 dp ocupando o
 * resto da linha.
 */
@Composable
fun CabecalhoGrupo(texto: String, modifier: Modifier = Modifier) {
    val tokens = LocalRioBusTokens.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.fillMaxWidth().padding(top = 16.dp, bottom = 6.dp)) {
        Text(texto.uppercase(), style = RioBusType.cabecalhoGrupo, color = tokens.textMuted)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f).height(1.dp).background(tokens.divider))
    }
}

/** Linha de ação de rodapé ("Opções", "Recolher opções"). */
@Composable
fun LinhaAcao(
    icone: ImageVector,
    rotulo: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    dica: String? = null
) {
    val tokens = LocalRioBusTokens.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) { role = Role.Button }
    ) {
        Icon(icone, null, tint = tokens.textSecondary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(rotulo, style = RioBusType.acao, color = tokens.textSecondary, modifier = Modifier.weight(1f))
        if (dica != null) Text(dica, style = RioBusType.contador, color = tokens.textMuted, maxLines = 1)
    }
}

/** Texto secundário de uma linha, com reticências. */
@Composable
fun TextoSecundario(
    texto: String,
    modifier: Modifier = Modifier,
    estilo: androidx.compose.ui.text.TextStyle = RioBusType.corpoPequeno,
    cor: Color = LocalRioBusTokens.current.textSecondary,
    linhas: Int = 1,
    alinhamento: TextAlign? = null
) {
    Text(
        texto, style = estilo, color = cor, maxLines = linhas,
        overflow = TextOverflow.Ellipsis, textAlign = alinhamento, modifier = modifier
    )
}

/** Separador vertical de 1 dp entre colunas/botões. */
@Composable
fun DivisorVertical(altura: Dp, modifier: Modifier = Modifier) {
    Box(modifier.width(1.dp).height(altura).background(LocalRioBusTokens.current.divider))
}

/** Grupo de botões-ícone da barra inferior: cartão único com divisores. */
@Composable
fun GrupoAcoesMapa(modifier: Modifier = Modifier, conteudo: @Composable RowScope.() -> Unit) {
    CartaoRioBus(modifier = modifier, shape = RioBusShape.cartao) {
        Row(verticalAlignment = Alignment.CenterVertically, content = conteudo)
    }
}

/** Botão-ícone de 48 × 52 da barra inferior do mapa. */
@Composable
fun AcaoMapa(
    icone: ImageVector,
    descricao: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LocalRioBusTokens.current.ink,
    conteudo: (@Composable () -> Unit)? = null
) {
    Surface(
        color = Color.Transparent,
        onClick = onClick,
        modifier = modifier
            .size(width = 48.dp, height = 52.dp)
            .semantics { contentDescription = descricao }
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (conteudo != null) conteudo() else Icon(icone, null, tint = tint, modifier = Modifier.size(21.dp))
        }
    }
}

/** Margem lateral padrão das camadas sobre o mapa. */
val MargemMapa = 12.dp
