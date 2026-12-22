package br.com.riobusrj.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.pluralStringResource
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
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
import br.com.riobusrj.ui.theme.LocalRioBusEscuro
import br.com.riobusrj.ui.theme.LocalRioBusTokens
import br.com.riobusrj.ui.theme.RioBusType
import br.com.riobusrj.util.CoresLinha

/**
 * Camadas desenhadas SOBRE o mapa: cartão do veículo, faixa de exceção,
 * estado de primeiro uso e barra inferior.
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
                        nomeDaLinha(veiculo)
                            ?: stringResource(R.string.mapa_linha, veiculo.linhaCodigo),
                        style = RioBusType.tituloCartao,
                        color = if (semConexao) tokens.textSecondary else tokens.ink,
                        maxLines = 1
                    )
                    TextoSecundario(subtituloVeiculo(veiculo, semConexao), estilo = RioBusType.corpoCartao)
                }
                IconeFechar(descricao = stringResource(R.string.veiculo_fechar), onClick = onFechar)
            }
            if (semConexao) {
                RodapeNota(
                    icone = Icons.Default.History,
                    texto = stringResource(R.string.veiculo_sem_metricas),
                    cor = tokens.alertOnSurfaceVariant,
                    fundo = tokens.alertFooter
                )
            } else {
                ColunasMetricas(veiculo)
            }
        }
    }
}

@Composable
private fun subtituloVeiculo(veiculo: Veiculo, semConexao: Boolean): String = when {
    semConexao -> "${veiculo.prefixo} · posição de ${horaCompleta(veiculo.recebidoEmMs)}"
    else -> when (val sentido = veiculo.sentido?.takeIf { it.isNotBlank() }) {
        null -> stringResource(R.string.veiculo_prefixo_sem_sentido, veiculo.prefixo)
        else -> stringResource(R.string.veiculo_prefixo_sentido, veiculo.prefixo, sentido)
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
                rotulo = stringResource(R.string.metrica_na_posicao),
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
                rotulo = stringResource(R.string.metrica_velocidade),
                valor = veiculo.velocidadeKmh?.let { "${it.toInt()}" } ?: "—",
                unidade = veiculo.velocidadeKmh?.let { stringResource(R.string.metrica_unidade_kmh) },
                modifier = Modifier.weight(1f)
            )
            DivisorVertical(altura = 58.dp)
            ColunaMetrica(
                rotulo = stringResource(rotuloPing(veiculo)),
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
    falhaConsulta: Boolean,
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
                    Text(
                        stringResource(
                            if (falhaConsulta) R.string.mapa_consulta_falhou else R.string.mapa_sem_veiculos
                        ),
                        style = RioBusType.tituloCartao,
                        color = tokens.ink,
                        maxLines = 1
                    )
                    TextoSecundario(descricao, estilo = RioBusType.corpoCartao)
                }
                IconeFechar(descricao = stringResource(R.string.mapa_fechar_aviso), onClick = onFechar)
            }
            RodapeNota(
                icone = if (falhaConsulta) Icons.Default.Refresh else Icons.Default.Schedule,
                texto = stringResource(
                    if (falhaConsulta) R.string.mapa_consulta_tentar_novamente else R.string.mapa_sem_veiculos_desc
                ),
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
            .size(48.dp)
            .clickable(onClick = onClick)
            .padding(12.dp)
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
                    stringResource(R.string.mapa_ultima_posicao),
                    style = TituloFaixa,
                    color = tokens.alertOnSurface,
                    maxLines = 2
                )
                TextoSecundario(
                    run {
                        val quando = ultimaAtualizacaoMs?.let { tempoDesde(it) }
                            ?: stringResource(R.string.tempo_ha_pouco)
                        val base = stringResource(R.string.tempo_atualizado, quando)
                        if (proximaTentativaSegundos == null) base
                        else stringResource(R.string.mapa_nova_tentativa, base, proximaTentativaSegundos)
                    },
                    cor = tokens.alertOnSurfaceVariant,
                    linhas = 2
                )
            }
            Spacer(Modifier.width(10.dp))
            BotaoCompacto(
                texto = stringResource(R.string.mapa_tentar),
                icone = Icons.Default.Refresh,
                onClick = onTentar,
                cor = tokens.alertAction,
                corTexto = tokens.alertOnAction
            )
        }
    }
}

/**
 * Primeiro uso (6a/6b). O botão "Escolher linhas" mora na barra inferior, ao
 * alcance do polegar; o cartão só explica. A permissão de localização é
 * oferecida num cartão à parte — nunca num diálogo do sistema na abertura.
 */
@Composable
internal fun CartaoPrimeiroUso(
    temPermissaoLocal: Boolean,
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
                    Gota(cor = corDestaque, lado = 24.dp, rumoGraus = 35f, contorno = 2.5.dp, miolo = 8.dp)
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
                        Text(stringResource(R.string.local_desligada), style = TituloFaixa, color = tokens.ink)
                        TextoSecundario(stringResource(R.string.local_para_centralizar))
                    }
                    // semantics{} nao e escopo @Composable: o texto sai antes.
                    val descricaoAtivar = stringResource(R.string.local_ativar)
                    Text(
                        stringResource(R.string.local_ativar_curto),
                        style = RioBusType.acao.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                        color = tokens.ink,
                        textDecoration = TextDecoration.Underline,
                        modifier = Modifier
                            .clickable(onClick = onAtivarLocal)
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 8.dp)
                            .semantics { contentDescription = descricaoAtivar }
                    )
                }
            }
        }
    }
}

/**
 * Barra inferior do mapa (rodada 2, §4). Primeiro uso: `my_location` + botão
 * primário "Escolher linhas". Com linhas: `my_location` à esquerda e o botão
 * "Linhas" com a contagem à direita. Ocultar parados vive nas configurações
 * (com lembrete no cabeçalho) e o refresh saiu: o polling já cobre, e em falha
 * a ação está na faixa "Tentar".
 */
@Composable
internal fun BarraInferior(
    quantidadeLinhas: Int,
    onLocalizacao: () -> Unit,
    onEscolher: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalRioBusTokens.current
    val escuro = LocalRioBusEscuro.current
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        GrupoAcoesMapa {
            AcaoMapa(
                icone = Icons.Default.MyLocation,
                descricao = stringResource(R.string.acao_minha_localizacao),
                onClick = onLocalizacao,
                modifier = Modifier.width(52.dp)
            )
        }
        if (quantidadeLinhas == 0) {
            BotaoPrimario(
                texto = stringResource(R.string.acao_escolher_linhas),
                icone = Icons.Default.Add,
                onClick = onEscolher,
                modifier = Modifier.weight(1f)
            )
        } else {
            Spacer(Modifier.weight(1f))
            // semantics{} nao e escopo @Composable: o texto sai antes.
            val descricao = pluralStringResource(R.plurals.barra_linhas_descricao, quantidadeLinhas, quantidadeLinhas)
            Surface(
                color = tokens.card,
                shape = RioBusShape.cartao,
                border = BorderStroke(BordaCartao, tokens.border),
                onClick = onEscolher,
                modifier = Modifier.height(52.dp).semantics(mergeDescendants = true) { contentDescription = descricao }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 16.dp, end = 12.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.PlaylistAdd, null, tint = tokens.ink,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.barra_linhas), style = RioBusType.botao, color = tokens.ink)
                    Spacer(Modifier.width(10.dp))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .height(24.dp)
                            .defaultMinSize(minWidth = 24.dp)
                            .background(if (escuro) tokens.cardAlt2 else tokens.cardAlt, RoundedCornerShape(7.dp))
                            .padding(horizontal = 7.dp)
                    ) {
                        Text(quantidadeLinhas.toString(), style = RioBusType.contagemChip, color = tokens.ink)
                    }
                }
            }
        }
    }
}

/**
 * Faixa de filtro (3a/3b): aparece acima da barra quando um chip filtra o
 * mapa. Diz que linha é, quantos estão no ar e oferece "Ver todas".
 */
@Composable
internal fun FaixaFiltro(
    rotulo: String,
    nome: String?,
    noAr: Int,
    cor: Color,
    onVerTodas: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalRioBusTokens.current
    Surface(
        color = tokens.card,
        shape = RioBusShape.cartaoMedio,
        shadowElevation = 8.dp,
        border = if (LocalRioBusEscuro.current) BorderStroke(BordaCartao, tokens.border) else null,
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 12.dp)
        ) {
            LinhaBadge(
                texto = rotulo,
                cor = cor,
                corTexto = Color(CoresLinha.textoSobre(cor.toArgb())),
                shape = RoundedCornerShape(8.dp),
                estilo = RioBusType.badgeLista,
                larguraMinima = 46.dp,
                altura = 32.dp
            )
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(
                    nome ?: stringResource(R.string.mapa_linha, rotulo),
                    style = TituloFaixa,
                    color = tokens.ink,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                TextoSecundario(pluralStringResource(R.plurals.filtro_so_esta_linha, noAr, noAr))
            }
            Text(
                stringResource(R.string.filtro_ver_todas),
                style = RioBusType.acao.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                color = tokens.ink,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier
                    .clickable(onClick = onVerTodas)
                    .heightIn(min = 48.dp)
                    .wrapContentHeight()
                    .padding(horizontal = 10.dp)
            )
        }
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

@Composable
private fun tempoDesde(ms: Long): String {
    val minutos = ((System.currentTimeMillis() - ms).coerceAtLeast(0) / 60_000).toInt()
    return if (minutos == 0) stringResource(R.string.tempo_agora)
    else stringResource(R.string.tempo_ha_minutos, minutos)
}
