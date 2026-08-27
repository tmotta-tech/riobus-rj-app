package br.com.riobusrj.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.ui.theme.LocalRioBusTokens
import br.com.riobusrj.ui.theme.RioBusType
import br.com.riobusrj.util.CoresLinha

/**
 * Folha de detalhe do veículo (telas 5a e 5b do handoff).
 *
 * A folha responde a uma pergunta por cartão — para onde vai, quão rápido,
 * quando falou pela última vez, a que distância está. Quando o sinal atrasa,
 * o cartão do ping é o único que muda de cor: é ele que perdeu confiança.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VeiculoDetalheSheet(
    veiculo: Veiculo,
    indice: Int,
    escuro: Boolean,
    seguindo: Boolean,
    sinalAtrasado: Boolean,
    usuarioLat: Double? = null,
    usuarioLon: Double? = null,
    onFechar: () -> Unit,
    onSeguir: () -> Unit,
    onCompartilhar: () -> Unit
) {
    val tokens = LocalRioBusTokens.current
    val corArgb = corDoVeiculo(veiculo, indice, escuro)
    val cor = Color(corArgb)
    val corTexto = Color(CoresLinha.textoSobre(corArgb))

    ModalBottomSheet(
        onDismissRequest = onFechar,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = tokens.sheet,
        shape = RioBusShape.folha,
        dragHandle = { AlcaFolha() }
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Cabecalho(
                veiculo = veiculo, cor = cor, corTexto = corTexto, onFechar = onFechar
            )
            FaixaSentido(veiculo = veiculo, cor = cor)
            GradeMetricas(
                veiculo = veiculo,
                sinalAtrasado = sinalAtrasado,
                usuarioLat = usuarioLat,
                usuarioLon = usuarioLon
            )
            Rodape(seguindo = seguindo, onSeguir = onSeguir, onCompartilhar = onCompartilhar)
        }
    }
}

@Composable
private fun Cabecalho(veiculo: Veiculo, cor: Color, corTexto: Color, onFechar: () -> Unit) {
    val tokens = LocalRioBusTokens.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 14.dp)
            .semantics(mergeDescendants = true) { heading() }
    ) {
        LinhaBadge(
            texto = veiculo.linhaCodigo,
            cor = cor,
            corTexto = corTexto,
            shape = RioBusShape.badgeDetalhe,
            estilo = RioBusType.badgeDetalhe,
            larguraMinima = 66.dp,
            altura = 52.dp,
            operadora = rotuloOperadora(veiculo.fonte)
        )
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(tituloDaLinha(veiculo), style = RioBusType.tituloDetalhe, color = tokens.ink, maxLines = 2)
            TextoSecundario(
                "${veiculo.prefixo} · ${rotuloOperadora(veiculo.fonte)}",
                estilo = RioBusType.monoCorpo
            )
        }
        BotaoIconeCartao(Icons.Default.Close, "Fechar detalhe", onFechar)
    }
}

/**
 * Faixa de sentido: a mesma seta do mapa, girada no rumo real, ao lado do
 * destino. Repetir o ícone aqui é o que liga a folha ao ponto no mapa.
 */
@Composable
private fun FaixaSentido(veiculo: Veiculo, cor: Color) {
    val tokens = LocalRioBusTokens.current
    CartaoRioBus(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 11.dp)
        ) {
            Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
                SetaLinha(cor = cor, rumoGraus = veiculo.direcaoGraus ?: 0f)
            }
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                RotuloMetrica("SENTIDO")
                Text(
                    veiculo.sentido?.takeIf { it.isNotBlank() } ?: "—",
                    style = RioBusType.tituloItem, color = tokens.ink, maxLines = 1
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                RotuloMetrica("RUMO")
                Text(
                    rumoLegivel(veiculo.direcaoGraus),
                    style = RioBusType.monoFaixa, color = tokens.ink, maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun GradeMetricas(
    veiculo: Veiculo,
    sinalAtrasado: Boolean,
    usuarioLat: Double?,
    usuarioLon: Double?
) {
    val tokens = LocalRioBusTokens.current
    val ping = idadePing(veiculo.recebidoEmMs)
    val distancia = distanciaLegivel(veiculo, usuarioLat, usuarioLon)
    val chegada = chegadaEstimadaMin(veiculo, usuarioLat, usuarioLon)

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CartaoMetrica(
                rotulo = "VELOCIDADE",
                valor = veiculo.velocidadeKmh?.let { "${it.toInt()}" } ?: "—",
                unidade = veiculo.velocidadeKmh?.let { "km/h" },
                modifier = Modifier.weight(1f)
            )
            CartaoMetrica(
                rotulo = "ÚLTIMO PING",
                valor = ping?.first ?: "—",
                unidade = ping?.second,
                sufixo = if (ping != null) "atrás" else null,
                corSufixo = if (sinalAtrasado) tokens.alert else tokens.ok,
                corBorda = if (sinalAtrasado) tokens.alert.copy(alpha = .45f) else tokens.border,
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CartaoMetrica(
                rotulo = "DE VOCÊ",
                valor = distancia?.first ?: "—",
                unidade = distancia?.second,
                modifier = Modifier.weight(1f)
            )
            CartaoMetrica(
                rotulo = "CHEGA EM",
                valor = chegada?.let { "~$it" } ?: "—",
                unidade = chegada?.let { "min" },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun CartaoMetrica(
    rotulo: String,
    valor: String,
    modifier: Modifier = Modifier,
    unidade: String? = null,
    sufixo: String? = null,
    corSufixo: Color = LocalRioBusTokens.current.textSecondary,
    corBorda: Color = LocalRioBusTokens.current.border
) {
    CartaoRioBus(modifier = modifier, corBorda = corBorda) {
        Column(
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            RotuloMetrica(rotulo)
            Spacer(Modifier.height(2.dp))
            ValorMetrica(
                valor = valor,
                unidade = unidade,
                trailing = sufixo?.let {
                    {
                        Text(
                            it,
                            style = RioBusType.unidadePequena,
                            color = corSufixo,
                            maxLines = 1
                        )
                    }
                }
            )
        }
    }
}

@Composable
private fun Rodape(seguindo: Boolean, onSeguir: () -> Unit, onCompartilhar: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 18.dp)
    ) {
        BotaoIconeCartao(
            icone = Icons.Default.Share,
            descricao = "Compartilhar veículo",
            onClick = onCompartilhar,
            lado = 52.dp,
            shape = RioBusShape.cartao,
            tint = LocalRioBusTokens.current.ink
        )
        BotaoPrimario(
            texto = if (seguindo) "Parar de seguir" else "Seguir este carro",
            icone = Icons.Default.GpsFixed,
            onClick = onSeguir,
            modifier = Modifier.weight(1f)
        )
    }
}
