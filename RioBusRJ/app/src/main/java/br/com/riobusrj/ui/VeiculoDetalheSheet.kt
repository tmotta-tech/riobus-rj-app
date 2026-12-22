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
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import br.com.riobusrj.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.model.SegmentoTracado
import br.com.riobusrj.data.model.TracadoProveniencia
import kotlin.math.roundToInt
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
    segmentosTracado: List<SegmentoTracado> = emptyList(),
    velocidadeMediaKmh: Double? = null,
    paradas: List<ParadaLinhaGtfs> = emptyList(),
    rumoGraus: Float? = veiculo.direcaoGraus,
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
            // Posição de minutos atrás não sustenta previsão de chegada.
            val estimativa = if (veiculo.sinalAtrasado) null else estimativaChegada(
                veiculo, usuarioLat, usuarioLon, segmentosTracado, velocidadeMediaKmh, paradas, rumoGraus,
                agoraMs = System.currentTimeMillis()
            )
            GradeMetricas(
                veiculo = veiculo,
                sinalAtrasado = sinalAtrasado,
                usuarioLat = usuarioLat,
                usuarioLon = usuarioLon,
                estimativa = estimativa
            )
            if (veiculo.timestampMs <= 0) {
                TextoSecundario(
                    stringResource(R.string.veiculo_sem_horario_gps),
                    linhas = 3,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }
            if (veiculo.sinalAtrasado) InformacaoSinalAtrasado(veiculo)
            estimativa?.ponto?.let { InformacaoPonto(it) }
            InformacaoTracado(segmentosTracado)
            Rodape(seguindo = seguindo, onSeguir = onSeguir, onCompartilhar = onCompartilhar)
        }
    }
}

/** Por que este ônibus aparece esmaecido e sem previsão: a origem atrasa a posição dele. */
@Composable
private fun InformacaoSinalAtrasado(veiculo: Veiculo) {
    val tokens = LocalRioBusTokens.current
    val minutos = (idadeObservacaoMs(veiculo, System.currentTimeMillis()) / 60_000).coerceAtLeast(1).toInt()
    CartaoRioBus(
        corBorda = tokens.alert.copy(alpha = .5f),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp)
        ) {
            androidx.compose.material3.Icon(Icons.Default.Info, null, tint = tokens.alert, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(
                    stringResource(R.string.veiculo_sinal_atrasado, minutos),
                    style = RioBusType.tituloOpcao,
                    color = tokens.ink,
                    maxLines = 2
                )
                TextoSecundario(stringResource(R.string.veiculo_sinal_atrasado_desc), linhas = 3)
            }
        }
    }
}

@Composable
private fun InformacaoTracado(segmentos: List<SegmentoTracado>) {
    val proveniencia = provenienciaDoTracado(segmentos) ?: return
    val tokens = LocalRioBusTokens.current
    val aproximado = proveniencia == TracadoProveniencia.RECONSTRUIDO_APROXIMADO
    val cor = if (aproximado) tokens.alert else tokens.ok
    CartaoRioBus(
        corBorda = cor.copy(alpha = .5f),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp)
        ) {
            androidx.compose.material3.Icon(Icons.Default.Info, null, tint = cor, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(
                    stringResource(if (aproximado) R.string.tracado_reconstruido else R.string.tracado_detro_oficial),
                    style = RioBusType.tituloOpcao,
                    color = tokens.ink,
                    maxLines = 2
                )
                if (aproximado) {
                    TextoSecundario(stringResource(R.string.tracado_reconstruido_desc), linhas = 2)
                }
            }
        }
    }
}

/** Qual ponto a previsão usa — ou o aviso de que o ônibus já passou dele. */
@Composable
private fun InformacaoPonto(ponto: PontoDeEmbarque) {
    val tokens = LocalRioBusTokens.current
    val passou = ponto is PontoDeEmbarque.JaPassou
    val cor = if (passou) tokens.alert else tokens.ok
    CartaoRioBus(
        corBorda = cor.copy(alpha = .5f),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp)
        ) {
            androidx.compose.material3.Icon(Icons.Default.Place, null, tint = cor, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(
                    stringResource(
                        if (passou) R.string.ponto_ja_passou else R.string.ponto_embarque,
                        ponto.parada.nome
                    ),
                    style = RioBusType.tituloOpcao,
                    color = tokens.ink,
                    maxLines = 2
                )
                TextoSecundario(
                    stringResource(R.string.ponto_caminhada, ponto.metrosUsuarioAoPonto.roundToInt()),
                    linhas = 1
                )
            }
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
            Text(
                nomeDaLinha(veiculo) ?: stringResource(R.string.mapa_linha, veiculo.linhaCodigo),
                style = RioBusType.tituloDetalhe, color = tokens.ink, maxLines = 2
            )
            TextoSecundario(
                "${veiculo.prefixo} · ${rotuloOperadora(veiculo.fonte)}",
                estilo = RioBusType.monoCorpo
            )
        }
        BotaoIconeCartao(Icons.Default.Close, stringResource(R.string.veiculo_fechar_detalhe), onFechar)
    }
}

/**
 * Faixa de sentido: a mesma gota do mapa, girada no rumo real, ao lado do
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
                Gota(cor = cor, lado = 18.dp, rumoGraus = veiculo.direcaoGraus ?: 0f, miolo = 6.dp)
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
    usuarioLon: Double?,
    estimativa: EstimativaChegada?
) {
    val tokens = LocalRioBusTokens.current
    // Atrasado na origem: o que importa é a idade do GPS, não a da chegada do dado.
    val ping = if (veiculo.sinalAtrasado) {
        val agora = System.currentTimeMillis()
        idadePing(agora - idadeObservacaoMs(veiculo, agora), agora)
    } else {
        idadePing(veiculo.recebidoEmMs)
    }
    val distancia = distanciaLegivel(veiculo, usuarioLat, usuarioLon)
    val chegada = estimativa?.faixa

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CartaoMetrica(
                rotulo = stringResource(R.string.metrica_velocidade),
                valor = veiculo.velocidadeKmh?.let { "${it.toInt()}" } ?: "—",
                unidade = veiculo.velocidadeKmh?.let { stringResource(R.string.metrica_unidade_kmh) },
                modifier = Modifier.weight(1f)
            )
            CartaoMetrica(
                rotulo = stringResource(rotuloPing(veiculo)),
                valor = ping?.first ?: "—",
                unidade = ping?.second,
                sufixo = if (ping != null) stringResource(R.string.metrica_sufixo_atras) else null,
                corSufixo = if (sinalAtrasado) tokens.alert else tokens.ok,
                corBorda = if (sinalAtrasado) tokens.alert.copy(alpha = .45f) else tokens.border,
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CartaoMetrica(
                rotulo = stringResource(R.string.metrica_de_voce),
                valor = distancia?.first ?: "—",
                unidade = distancia?.second,
                modifier = Modifier.weight(1f)
            )
            CartaoMetrica(
                rotulo = stringResource(rotuloEta(ateOPonto = estimativa?.ponto != null)),
                valor = chegada?.texto ?: "—",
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
            descricao = stringResource(R.string.veiculo_compartilhar),
            onClick = onCompartilhar,
            lado = 52.dp,
            shape = RioBusShape.cartao,
            tint = LocalRioBusTokens.current.ink
        )
        BotaoPrimario(
            texto = if (seguindo) stringResource(R.string.veiculo_parar_seguir) else stringResource(R.string.veiculo_seguir),
            icone = Icons.Default.GpsFixed,
            onClick = onSeguir,
            modifier = Modifier.weight(1f)
        )
    }
}
