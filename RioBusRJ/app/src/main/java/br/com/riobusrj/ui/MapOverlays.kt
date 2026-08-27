package br.com.riobusrj.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import br.com.riobusrj.R
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.ui.theme.LocalReducedMotion
import br.com.riobusrj.ui.theme.LocalRioBusEscuro
import br.com.riobusrj.ui.theme.LocalRioBusTokens
import br.com.riobusrj.ui.theme.RioBusType
import br.com.riobusrj.util.CoresLinha

/**
 * Camadas desenhadas SOBRE o mapa: cartão do veículo, faixa de exceção,
 * estado de primeiro uso, barra inferior e o anel do veículo selecionado.
 * Ficam separadas de MapScreen para que a tela cuide só de estado e câmera.
 */

private val TituloFaixa = RioBusType.tituloOpcao.copy(fontSize = 13.sp)

/**
 * Cartão do veículo selecionado (tela 3a). Sem conexão ele perde as métricas
 * e ganha um rodapé âmbar — manter números que já não valem seria pior do que
 * dizer que não valem.
 */
@Composable
internal fun CartaoVeiculo(
    veiculo: Veiculo,
    indice: Int,
    escuro: Boolean,
    semConexao: Boolean,
    onAbrir: () -> Unit,
    onFechar: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalRioBusTokens.current
    val corArgb = corDoVeiculo(veiculo, indice, escuro)
    val cor = Color(corArgb)
    val corTextoBadge = Color(CoresLinha.textoSobre(corArgb))
    val borda = when {
        semConexao -> BorderStroke(BordaCartao, tokens.alertBorder)
        escuro -> BorderStroke(BordaCartao, tokens.border)
        else -> null
    }

    Surface(
        color = tokens.card,
        shape = RioBusShape.cartaoGrande,
        shadowElevation = 10.dp,
        border = borda,
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onAbrir)
            .semantics(mergeDescendants = true) { heading() }
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                LinhaBadge(
                    texto = veiculo.linhaCodigo,
                    cor = if (semConexao) cor.copy(alpha = .5f) else cor,
                    corTexto = corTextoBadge,
                    shape = RioBusShape.badgeCartao,
                    estilo = RioBusType.badgeCartao,
                    larguraMinima = 62.dp,
                    altura = 48.dp,
                    operadora = rotuloOperadora(veiculo.fonte)
                )
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(
                        tituloDaLinha(veiculo),
                        style = RioBusType.tituloCartao,
                        color = if (semConexao) tokens.textSecondary else tokens.ink,
                        maxLines = 1
                    )
                    TextoSecundario(subtituloVeiculo(veiculo, semConexao), estilo = RioBusType.corpoCartao)
                }
                IconeFechar(descricao = "Fechar veículo", onClick = onFechar)
            }
            if (semConexao) {
                RodapeNota(
                    icone = Icons.Default.History,
                    texto = "Velocidade e rumo indisponíveis sem sinal",
                    cor = tokens.alertOnSurfaceVariant,
                    fundo = tokens.alertFooter
                )
            } else {
                ColunasMetricas(veiculo)
            }
        }
    }
}

private fun subtituloVeiculo(veiculo: Veiculo, semConexao: Boolean): String = when {
    semConexao -> "${veiculo.prefixo} · posição de ${horaCompleta(veiculo.recebidoEmMs)}"
    else -> {
        val sentido = veiculo.sentido?.takeIf { it.isNotBlank() }
        "prefixo ${veiculo.prefixo} · " + (sentido?.let { "sentido $it" } ?: "sentido indisponível")
    }
}

@Composable
private fun ColunasMetricas(veiculo: Veiculo) {
    val tokens = LocalRioBusTokens.current
    val ping = idadePing(veiculo.recebidoEmMs)
    Column {
        Box(Modifier.fillMaxWidth().height(1.dp).background(tokens.divider))
        Row(Modifier.fillMaxWidth()) {
            ColunaMetrica(
                rotulo = "NA POSIÇÃO",
                valor = ping?.let { "${it.first}${it.second}" } ?: "—",
                modifier = Modifier.weight(1f),
                trailing = {
                    Icon(
                        Icons.Default.SignalCellularAlt, null, tint = tokens.ok,
                        modifier = Modifier.size(14.dp)
                    )
                }
            )
            DivisorVertical(altura = 58.dp)
            ColunaMetrica(
                rotulo = "VELOCIDADE",
                valor = veiculo.velocidadeKmh?.let { "${it.toInt()}" } ?: "—",
                unidade = veiculo.velocidadeKmh?.let { "km/h" },
                modifier = Modifier.weight(1f)
            )
            DivisorVertical(altura = 58.dp)
            ColunaMetrica(
                rotulo = "ÚLTIMO PING",
                valor = horaCompleta(veiculo.recebidoEmMs),
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun ColunaMetrica(
    rotulo: String,
    valor: String,
    modifier: Modifier = Modifier,
    unidade: String? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Column(modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
        RotuloMetrica(rotulo)
        ValorMetrica(
            valor = valor,
            unidade = unidade,
            estilo = RioBusType.valorCartao,
            estiloUnidade = RioBusType.unidadePequena,
            trailing = trailing
        )
    }
}

/** Cartão de "nenhum ônibus no ar" — ocupa o lugar do cartão do veículo. */
@Composable
internal fun CartaoSemVeiculos(
    rotuloLinha: String,
    descricao: String,
    onFechar: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalRioBusTokens.current
    Surface(
        color = tokens.card,
        shape = RioBusShape.cartaoGrande,
        shadowElevation = 10.dp,
        border = BorderStroke(BordaCartao, tokens.border),
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() }
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                LinhaBadge(
                    texto = rotuloLinha,
                    cor = tokens.badgeNeutro,
                    corTexto = tokens.textSecondary,
                    shape = RioBusShape.badgeCartao,
                    estilo = RioBusType.badgeCartao,
                    larguraMinima = 62.dp,
                    altura = 48.dp
                )
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("Nenhum ônibus no ar", style = RioBusType.tituloCartao, color = tokens.ink, maxLines = 1)
                    TextoSecundario(descricao, estilo = RioBusType.corpoCartao)
                }
                IconeFechar(descricao = "Fechar aviso", onClick = onFechar)
            }
            RodapeNota(
                icone = Icons.Default.Schedule,
                texto = "Fora do horário de operação ou sem GPS na frota",
                cor = tokens.textSecondary,
                fundo = tokens.cardAlt.copy(alpha = .45f)
            )
        }
    }
}

@Composable
private fun IconeFechar(descricao: String, onClick: () -> Unit) {
    Icon(
        Icons.Default.Close,
        null,
        tint = LocalRioBusTokens.current.textMuted,
        modifier = Modifier
            .size(36.dp)
            .clickable(onClick = onClick)
            .padding(8.dp)
            .semantics { contentDescription = descricao }
    )
}

/** Rodapé do cartão: régua de 1 dp + ícone + frase curta. */
@Composable
private fun RodapeNota(icone: ImageVector, texto: String, cor: Color, fundo: Color) {
    val tokens = LocalRioBusTokens.current
    Column {
        Box(Modifier.fillMaxWidth().height(1.dp).background(tokens.divider))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(fundo)
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Icon(icone, null, tint = cor, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
            Text(texto, style = RioBusType.notaRodape, color = cor, maxLines = 2)
        }
    }
}

/**
 * Faixa de "sem conexão" (tela 6a): o que está sendo mostrado, há quanto
 * tempo, e a única ação útil — tentar de novo.
 */
@Composable
internal fun FaixaSemConexao(
    ultimaAtualizacaoMs: Long?,
    proximaTentativaSegundos: Int?,
    onTentar: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalRioBusTokens.current
    Surface(
        color = tokens.alertSurface,
        shape = RioBusShape.cartao,
        border = BorderStroke(BordaCartao, tokens.alertBorder),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Mostrando a última posição conhecida",
                    style = TituloFaixa,
                    color = tokens.alertOnSurface,
                    maxLines = 2
                )
                TextoSecundario(
                    buildString {
                        append("atualizado ")
                        append(ultimaAtualizacaoMs?.let(::tempoDesde) ?: "há pouco")
                        if (proximaTentativaSegundos != null) {
                            append(" · nova tentativa em $proximaTentativaSegundos s")
                        }
                    },
                    cor = tokens.alertOnSurfaceVariant,
                    linhas = 2
                )
            }
            Spacer(Modifier.width(10.dp))
            BotaoCompacto(
                texto = "Tentar",
                icone = Icons.Default.Refresh,
                onClick = onTentar,
                cor = tokens.alertAction,
                corTexto = tokens.alertOnAction
            )
        }
    }
}

/**
 * Primeiro uso (tela 6b). A permissão de localização é oferecida aqui, num
 * cartão à parte — nunca num diálogo do sistema logo na abertura.
 */
@Composable
internal fun CartaoPrimeiroUso(
    temPermissaoLocal: Boolean,
    onEscolher: () -> Unit,
    onAtivarLocal: () -> Unit,
    corDestaque: Color,
    modifier: Modifier = Modifier
) {
    val tokens = LocalRioBusTokens.current
    Column(modifier) {
        Surface(
            color = tokens.card,
            shape = RioBusShape.cartaoEstado,
            shadowElevation = 14.dp,
            border = BorderStroke(BordaCartao, tokens.border)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 28.dp, bottom = 24.dp)
            ) {
                Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(52.dp).background(tokens.cardAlt, CircleShape))
                    SetaLinha(cor = corDestaque, rumoGraus = 35f, largura = 24.dp, altura = 28.dp)
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    stringResource(R.string.vazio_titulo),
                    style = RioBusType.tituloEstado,
                    color = tokens.ink,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.vazio_desc),
                    style = RioBusType.corpo,
                    color = tokens.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(250.dp)
                )
                Spacer(Modifier.height(20.dp))
                BotaoPrimario(
                    texto = stringResource(R.string.vazio_botao),
                    icone = Icons.Default.Add,
                    onClick = onEscolher,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        if (mostrarAcaoLocalizacaoDesligada(temPermissaoLocal)) {
            CartaoRioBus(
                shape = RioBusShape.cartaoMedio,
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp)
                ) {
                    Icon(
                        Icons.Default.LocationOff, null, tint = tokens.textSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(Modifier.weight(1f).padding(start = 11.dp)) {
                        Text("Localização desligada", style = TituloFaixa, color = tokens.ink)
                        TextoSecundario("para centralizar o mapa em você")
                    }
                    Text(
                        "Ativar",
                        style = RioBusType.acao.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                        color = tokens.ink,
                        textDecoration = TextDecoration.Underline,
                        modifier = Modifier
                            .clickable(onClick = onAtivarLocal)
                            .padding(8.dp)
                            .semantics { contentDescription = "Ativar localização" }
                    )
                }
            }
        }
    }
}

/**
 * Anel pulsante do veículo selecionado. Desenhado em espaço de tela (não no
 * mapa) para manter os 64 dp do handoff em qualquer nível de zoom.
 */
@Composable
internal fun AnelSelecao(centro: Offset?, cor: Color, modifier: Modifier = Modifier) {
    if (centro == null) return
    val reduz = LocalReducedMotion.current
    val transicao = rememberInfiniteTransition(label = "pulso")
    val progresso by transicao.animateFloat(
        initialValue = 0f,
        targetValue = if (reduz) 0f else 1f,
        animationSpec = infiniteRepeatable(
            tween(2_400, easing = FastOutSlowInEasing), RepeatMode.Restart
        ),
        label = "progresso"
    )
    Canvas(modifier.fillMaxSize()) {
        val escala = .6f + progresso * 1.6f
        drawCircle(
            color = cor.copy(alpha = .55f * (1f - progresso)),
            radius = 32.dp.toPx() * escala,
            center = centro
        )
    }
}

/** Barra inferior do mapa: grupo de ações-ícone + botão principal. */
@Composable
internal fun BarraInferior(
    ocultarInativos: Boolean,
    semConexao: Boolean,
    atualizando: Boolean,
    onLocalizacao: () -> Unit,
    onOcultar: () -> Unit,
    onAtualizar: () -> Unit,
    onEscolher: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalRioBusTokens.current
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        GrupoAcoesMapa {
            AcaoMapa(
                icone = Icons.Default.MyLocation,
                descricao = stringResource(R.string.acao_minha_localizacao),
                onClick = onLocalizacao
            )
            DivisorVertical(altura = 52.dp)
            AcaoMapa(
                icone = if (ocultarInativos) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                descricao = stringResource(
                    if (ocultarInativos) R.string.acao_mostrar_inativos
                    else R.string.acao_ocultar_inativos
                ),
                onClick = onOcultar,
                tint = if (ocultarInativos) tokens.ink else tokens.textSecondary
            )
            if (mostrarAcaoAtualizar(semConexao)) {
                DivisorVertical(altura = 52.dp)
                AcaoMapa(
                    icone = Icons.Default.Refresh,
                    descricao = stringResource(R.string.acao_atualizar),
                    onClick = onAtualizar,
                    conteudo = if (atualizando) {
                        { AnelBuscando(cor = tokens.live, corTrilha = tokens.divider) }
                    } else null
                )
            }
        }
        BotaoPrimario(
            texto = stringResource(R.string.acao_escolher_linhas),
            icone = Icons.Default.Add,
            onClick = onEscolher,
            modifier = Modifier.weight(1f)
        )
    }
}

/** Véu sobre o mapa no primeiro uso — o mapa vira pano de fundo. */
@Composable
internal fun VeuMapa(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(LocalRioBusTokens.current.veil))
}

@Composable
internal fun corDeDestaquePadrao(): Color =
    Color(CoresLinha.argb(CoresLinha.hueDoIndice(0), LocalRioBusEscuro.current))

private fun tempoDesde(ms: Long): String {
    val minutos = ((System.currentTimeMillis() - ms).coerceAtLeast(0) / 60_000).toInt()
    return if (minutos == 0) "agora" else "há $minutos min"
}
