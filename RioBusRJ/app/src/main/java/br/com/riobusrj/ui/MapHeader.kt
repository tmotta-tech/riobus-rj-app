package br.com.riobusrj.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import br.com.riobusrj.R
import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.ui.theme.LocalRioBusEscuro
import br.com.riobusrj.ui.theme.LocalRioBusTokens
import br.com.riobusrj.ui.theme.RioBusType
import br.com.riobusrj.util.CoresLinha

/**
 * Estado que o cabeçalho comunica. É derivado do UiState num único lugar para
 * que rótulo, cor e indicador nunca discordem entre si.
 */
internal enum class EstadoCabecalho { AO_VIVO, BUSCANDO, SINAL_ATRASADO, SEM_CONEXAO, EM_ESPERA }

internal fun estadoCabecalho(state: UiState): EstadoCabecalho = when {
    state.semConexao -> EstadoCabecalho.SEM_CONEXAO
    state.selecionadas.isEmpty() -> EstadoCabecalho.EM_ESPERA
    state.atualizando -> EstadoCabecalho.BUSCANDO
    state.statusFontes.values.any { it.estado == EstadoFonte.STALE } -> EstadoCabecalho.SINAL_ATRASADO
    else -> EstadoCabecalho.AO_VIVO
}

@StringRes
internal fun rotuloCabecalho(estado: EstadoCabecalho): Int = when (estado) {
    EstadoCabecalho.AO_VIVO -> R.string.cabecalho_ao_vivo
    EstadoCabecalho.BUSCANDO -> R.string.cabecalho_buscando
    EstadoCabecalho.SINAL_ATRASADO -> R.string.cabecalho_sinal_atrasado
    EstadoCabecalho.SEM_CONEXAO -> R.string.cabecalho_sem_conexao
    EstadoCabecalho.EM_ESPERA -> R.string.cabecalho_em_espera
}

@Composable
internal fun MapHeader(
    state: UiState,
    modifier: Modifier = Modifier,
    onRemover: (LinhaSelecionada) -> Unit,
    onFiltro: (LinhaSelecionada) -> Unit = {},
    onOpcoes: () -> Unit = {}
) {
    Column(modifier) {
        BarraStatus(state = state, onOpcoes = onOpcoes)
        if (state.selecionadas.isNotEmpty()) {
            ChipsLinhas(state = state, onFiltro = onFiltro, onRemover = onRemover)
        }
    }
}

/**
 * Cabeçalho de 44 dp em três zonas: indicador + rótulo · horário · `tune`.
 * Sem conexão troca a superfície inteira por âmbar; sinal atrasado mantém a
 * superfície e troca só o ponto — é uma degradação, não uma interrupção.
 */
@Composable
private fun BarraStatus(state: UiState, onOpcoes: () -> Unit) {
    val tokens = LocalRioBusTokens.current
    val escuro = LocalRioBusEscuro.current
    val estado = estadoCabecalho(state)
    val offline = estado == EstadoCabecalho.SEM_CONEXAO

    val corFundo = if (offline) tokens.alertHeader else tokens.headerSurface
    val corTexto = if (offline) tokens.alertOnHeader else tokens.onHeaderSurface
    val corRelogio = when {
        offline -> tokens.alertOnHeader.copy(alpha = .62f)
        escuro -> tokens.textSecondary
        else -> tokens.textMuted
    }
    val temBorda = escuro && !offline

    Surface(
        color = corFundo,
        shape = RioBusShape.cartao,
        shadowElevation = 6.dp,
        border = if (temBorda) BorderStroke(1.dp, tokens.border) else null,
        modifier = Modifier.fillMaxWidth().height(44.dp).semantics(mergeDescendants = true) {
            liveRegion = LiveRegionMode.Polite
            heading()
        }
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 14.dp)) {
                IndicadorEstado(estado = estado, corTexto = corTexto)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(rotuloCabecalho(estado)), color = corTexto, style = RioBusType.rotuloEstado, maxLines = 1)
            }
            Text(
                text = state.ultimaAtualizacaoMs?.let(::horaCompleta) ?: "--:--:--",
                color = corRelogio,
                style = RioBusType.relogio,
                maxLines = 1,
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.End
            )
            Surface(
                color = Color.Transparent,
                onClick = onOpcoes,
                modifier = Modifier.fillMaxHeight().semantics { contentDescription = "Abrir opções" }
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 14.dp)) {
                    Icon(Icons.Default.Tune, null, tint = corTexto, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun IndicadorEstado(estado: EstadoCabecalho, corTexto: Color) {
    val tokens = LocalRioBusTokens.current
    when (estado) {
        EstadoCabecalho.SEM_CONEXAO ->
            Icon(Icons.Default.CloudOff, null, tint = corTexto, modifier = Modifier.size(18.dp))
        EstadoCabecalho.BUSCANDO ->
            AnelBuscando(cor = tokens.live, corTrilha = corTexto.copy(alpha = .25f))
        EstadoCabecalho.SINAL_ATRASADO -> PontoEstado(cor = tokens.alert)
        EstadoCabecalho.EM_ESPERA -> PontoEstado(cor = tokens.textMuted, comHalo = false)
        EstadoCabecalho.AO_VIVO -> PontoEstado(cor = tokens.live)
    }
}

/**
 * Chips das linhas acompanhadas. O chip carrega a cor da linha e, quando não
 * há veículos, explica por quê: barra pulsando enquanto busca, "0 no ar"
 * quando a busca terminou vazia.
 */
@Composable
private fun ChipsLinhas(
    state: UiState,
    onFiltro: (LinhaSelecionada) -> Unit,
    onRemover: (LinhaSelecionada) -> Unit
) {
    val tokens = LocalRioBusTokens.current
    val escuro = LocalRioBusEscuro.current
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(top = 8.dp)
    ) {
        itemsIndexed(state.selecionadas, key = { _, it -> it.chaveId }) { indice, linha ->
            val contagem = contagemDoChip(linha, state.veiculos.values)
            val carregando = contagem == 0 && (state.atualizando || state.ultimaAtualizacaoMs == null)
            val vazio = contagem == 0 && !carregando
            val corLinha = Color(CoresLinha.argbDaSelecao(linha, indice, escuro))
            val corBadge = if (vazio) tokens.badgeNeutro else corLinha
            val corTextoBadge =
                if (vazio) tokens.textSecondary else Color(CoresLinha.textoSobre(corLinha.toArgb()))
            val filtrada = state.filtroLinhaId == linha.chaveId
            val rotulo = if (linha is LinhaSelecionada.Brt && linha.codigo == null) "BRT" else linha.rotulo

            Surface(
                color = tokens.card,
                shape = RioBusShape.chip,
                border = BorderStroke(
                    BordaCartao,
                    if (filtrada) tokens.borderStrong else tokens.border
                ),
                modifier = Modifier
                    .height(36.dp)
                    .clip(RioBusShape.chip)
                    .combinedClickable(
                        role = Role.Tab,
                        onClick = { onFiltro(linha) },
                        onLongClick = { onRemover(linha) }
                    )
                    .semantics(mergeDescendants = true) {
                        contentDescription = descricaoChip(rotulo, contagem, carregando, filtrada)
                    }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(
                        start = 4.dp,
                        end = if (carregando || vazio) 10.dp else 4.dp
                    )
                ) {
                    LinhaBadge(
                        texto = rotulo,
                        cor = corBadge,
                        corTexto = corTextoBadge,
                        estilo = if (rotulo.length > 4) RioBusType.badgeChipLongo else RioBusType.badgeChip,
                        larguraMinima = if (rotulo.length > 4) 54.dp else 46.dp,
                        altura = 26.dp
                    )
                    if (carregando) {
                        Spacer(Modifier.width(7.dp))
                        BarraShimmer(cor = tokens.ink)
                    } else if (vazio) {
                        Spacer(Modifier.width(7.dp))
                        Text(
                            "0 no ar",
                            style = RioBusType.rotuloChip,
                            color = tokens.textSecondary,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

private fun descricaoChip(
    rotulo: String,
    contagem: Int,
    carregando: Boolean,
    filtrada: Boolean
): String {
    val situacao = when {
        carregando -> "buscando veículos"
        contagem == 0 -> "nenhum veículo no ar"
        contagem == 1 -> "1 veículo no ar"
        else -> "$contagem veículos no ar"
    }
    val acao = if (filtrada) {
        "filtro ativo. Toque para mostrar todas; toque e segure para remover"
    } else {
        "Toque para filtrar; toque e segure para remover"
    }
    return "$rotulo, $situacao. $acao"
}

internal fun contagemDoChip(linha: LinhaSelecionada, veiculos: Collection<Veiculo>): Int =
    veiculos.count { veiculo ->
        when (linha) {
            is LinhaSelecionada.Sppo -> veiculo.fonte == Fonte.SPPO &&
                linha.codigo.equals(veiculo.linhaCodigo, ignoreCase = true)
            is LinhaSelecionada.Brt -> veiculo.fonte == Fonte.BRT &&
                (linha.codigo == null || linha.codigo.equals(veiculo.linhaCodigo, ignoreCase = true))
        }
    }
