package br.com.riobusrj.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import br.com.riobusrj.R
import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.ui.theme.LocalRioBusEscuro
import br.com.riobusrj.ui.theme.LocalRioBusTokens
import br.com.riobusrj.ui.theme.RioBusType
import br.com.riobusrj.util.CoresLinha
import kotlinx.coroutines.delay

/**
 * Estado que o cabeçalho comunica. É derivado de CabecalhoState num só lugar para
 * que rótulo, cor e indicador nunca discordem entre si.
 */
internal enum class EstadoCabecalho { AO_VIVO, BUSCANDO, SINAL_ATRASADO, SEM_CONEXAO, EM_ESPERA }

internal fun estadoCabecalho(state: CabecalhoState): EstadoCabecalho = when {
    state.semConexao -> EstadoCabecalho.SEM_CONEXAO
    state.selecionadas.isEmpty() -> EstadoCabecalho.EM_ESPERA
    state.atualizando || state.carregandoCatalogo -> EstadoCabecalho.BUSCANDO
    state.statusFontes.values.any {
        it.estado == EstadoFonte.STALE || it.estado == EstadoFonte.ERROR
    } -> EstadoCabecalho.SINAL_ATRASADO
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

/**
 * De quando é o dado que o complemento descreve. Com sinal atrasado vale o
 * GPS mais velho entre as fontes atrasadas; nos outros estados, a última rodada.
 */
internal fun referenciaIdade(state: CabecalhoState, estado: EstadoCabecalho): Long? =
    if (estado == EstadoCabecalho.SINAL_ATRASADO) {
        state.statusFontes.values
            .filter { it.estado == EstadoFonte.STALE || it.estado == EstadoFonte.ERROR }
            .mapNotNull { it.dadosEmMs }
            .minOrNull() ?: state.ultimaAtualizacaoMs
    } else {
        state.ultimaAtualizacaoMs
    }

/** "8 s" até 59 s, depois "N min". */
internal data class Idade(val valor: Int, val emMinutos: Boolean)

internal fun idadeDe(referenciaMs: Long, agoraMs: Long): Idade {
    val segundos = ((agoraMs - referenciaMs).coerceAtLeast(0) / 1_000).toInt()
    return if (segundos < 60) Idade(segundos, false) else Idade(segundos / 60, true)
}

/** Ônibus que o "Ocultar parados" está tirando do mapa agora. */
internal fun contarOcultos(state: CabecalhoState, agoraMs: Long): Int =
    if (!state.ocultarInativos) 0
    else state.veiculos.size - selecionarMarcadores(state.veiculos.values, true, agoraMs).size

/**
 * Cabeçalho do mapa (rodada 2, 5a/5b): uma superfície só com a linha de
 * status em cima e a faixa de chips embaixo. Sem conexão só a linha de status
 * fica âmbar — a faixa continua mostrando o que se sabe.
 */
@Composable
internal fun MapHeader(
    state: CabecalhoState,
    modifier: Modifier = Modifier,
    onRemover: (LinhaSelecionada) -> Unit,
    onFiltro: (LinhaSelecionada?) -> Unit = {},
    onOpcoes: () -> Unit = {}
) {
    val tokens = LocalRioBusTokens.current
    val escuro = LocalRioBusEscuro.current
    val fonteGrande = LocalDensity.current.fontScale >= 1.3f
    Surface(
        color = tokens.headerSurface,
        shape = RioBusShape.cartaoMedio,
        shadowElevation = 6.dp,
        border = if (escuro) BorderStroke(1.dp, tokens.border) else null,
        modifier = modifier.fillMaxWidth()
    ) {
        Column {
            LinhaStatus(state = state, fonteGrande = fonteGrande, onOpcoes = onOpcoes)
            if (state.selecionadas.isNotEmpty()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(if (escuro) tokens.divider else tokens.onHeaderSurface.copy(alpha = .10f))
                )
                FaixaChips(state = state, fonteGrande = fonteGrande, onFiltro = onFiltro, onRemover = onRemover)
            }
        }
    }
}

/**
 * Linha de status de 44 dp: indicador · rótulo · idade do dado · [parados] · `tune`.
 * A idade corre a cada segundo, mas só a troca de estado é anunciada.
 */
@Composable
private fun LinhaStatus(state: CabecalhoState, fonteGrande: Boolean, onOpcoes: () -> Unit) {
    val tokens = LocalRioBusTokens.current
    val estado = estadoCabecalho(state)
    val offline = estado == EstadoCabecalho.SEM_CONEXAO
    val corFundo = if (offline) tokens.alertHeader else Color.Transparent
    val corTexto = if (offline) tokens.alertOnHeader else tokens.onHeaderSurface
    val corComplemento = when (estado) {
        EstadoCabecalho.SINAL_ATRASADO -> tokens.alert
        EstadoCabecalho.SEM_CONEXAO -> tokens.alertOnHeader.copy(alpha = .78f)
        else -> tokens.onHeaderSecondary
    }

    var agora by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            agora = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val complemento = complementoStatus(state, estado, agora, fonteGrande)
    val ocultos = contarOcultos(state, agora)
    val rotulo = stringResource(rotuloCabecalho(estado))

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(corFundo)
            .heightIn(min = if (fonteGrande) 52.dp else 44.dp)
            .padding(start = 14.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {
                heading()
                liveRegion = LiveRegionMode.Polite
                // Só o rótulo: a idade mudando a cada segundo não deve ser lida.
                contentDescription = rotulo
            }
        ) {
            IndicadorEstado(estado = estado, corTexto = corTexto)
            Spacer(Modifier.width(8.dp))
            Text(rotulo, color = corTexto, style = RioBusType.rotuloEstado, maxLines = 1)
            if (complemento != null) {
                Spacer(Modifier.width(6.dp))
                Text(
                    "· $complemento",
                    color = corComplemento,
                    style = RioBusType.idadeDado,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clearAndSetSemantics { }
                )
            }
        }
        if (ocultos > 0) {
            PilulaParados(quantidade = ocultos, onClick = onOpcoes)
        }
        // semantics{} nao e escopo @Composable: o texto sai antes.
        val descricaoOpcoes = stringResource(R.string.mapa_abrir_opcoes)
        Surface(
            color = Color.Transparent,
            onClick = onOpcoes,
            modifier = Modifier.size(48.dp).semantics { contentDescription = descricaoOpcoes }
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Tune, null, tint = corTexto, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun complementoStatus(
    state: CabecalhoState,
    estado: EstadoCabecalho,
    agoraMs: Long,
    curto: Boolean
): String? {
    if (estado == EstadoCabecalho.EM_ESPERA) {
        return stringResource(R.string.cabecalho_nenhuma_linha)
    }
    if (estado == EstadoCabecalho.BUSCANDO) {
        val n = state.selecionadas.size
        return if (curto) null else pluralStringResource(R.plurals.cabecalho_consultando, n, n)
    }
    val referencia = referenciaIdade(state, estado) ?: return null
    val idade = idadeDe(referencia, agoraMs)
    val ha = if (idade.emMinutos) {
        stringResource(R.string.cabecalho_ha_min, idade.valor)
    } else {
        stringResource(R.string.cabecalho_ha_s, idade.valor)
    }
    if (curto) return ha
    return when (estado) {
        EstadoCabecalho.SINAL_ATRASADO -> if (idade.emMinutos) {
            stringResource(R.string.cabecalho_dados_de_min, idade.valor)
        } else {
            stringResource(R.string.cabecalho_dados_de_s, idade.valor)
        }
        EstadoCabecalho.SEM_CONEXAO -> stringResource(R.string.cabecalho_ultima_posicao, ha)
        else -> stringResource(R.string.cabecalho_atualizado, ha)
    }
}

/** Lembrete de "Ocultar parados" ligado: 26 dp, `visibility_off` + "N parados". */
@Composable
private fun PilulaParados(quantidade: Int, onClick: () -> Unit) {
    val tokens = LocalRioBusTokens.current
    val texto = pluralStringResource(R.plurals.cabecalho_parados, quantidade, quantidade)
    Surface(
        color = tokens.chipSurface,
        shape = RoundedCornerShape(13.dp),
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp).padding(vertical = 11.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.height(26.dp).padding(horizontal = 9.dp)
        ) {
            Icon(Icons.Default.VisibilityOff, null, tint = tokens.onHeaderSurface, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            Text(texto, style = RioBusType.idadeDado, color = tokens.onHeaderSurface, maxLines = 1)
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
 * Faixa de chips de 48 dp: "Todas" + uma ficha por linha. Os últimos 14% à
 * direita esmaecem para sugerir que a faixa rola.
 */
@Composable
private fun FaixaChips(
    state: CabecalhoState,
    fonteGrande: Boolean,
    onFiltro: (LinhaSelecionada?) -> Unit,
    onRemover: (LinhaSelecionada) -> Unit
) {
    val tokens = LocalRioBusTokens.current
    val escuro = LocalRioBusEscuro.current
    val carregandoGeral = state.atualizando || state.ultimaAtualizacaoMs == null
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (fonteGrande) 56.dp else 48.dp)
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithContent {
                drawContent()
                val inicio = size.width * .86f
                drawRect(
                    brush = Brush.horizontalGradient(
                        0f to Color.Black, 1f to Color.Transparent,
                        startX = inicio, endX = size.width
                    ),
                    topLeft = androidx.compose.ui.geometry.Offset(inicio, 0f),
                    size = androidx.compose.ui.geometry.Size(size.width - inicio, size.height),
                    blendMode = BlendMode.DstIn
                )
            }
    ) {
        if (state.selecionadas.size >= 2) {
            item(key = "todas") {
                val total = state.veiculos.size
                ChipTodas(
                    total = total,
                    carregando = total == 0 && carregandoGeral,
                    selecionado = state.filtroLinhaId == null,
                    fonteGrande = fonteGrande,
                    onClick = { onFiltro(null) }
                )
            }
        }
        itemsIndexed(state.selecionadas, key = { _, it -> it.chaveId }) { indice, linha ->
            val contagem = contagemDoChip(linha, state.veiculos.values)
            val carregando = contagem == 0 && carregandoGeral
            val vazio = contagem == 0 && !carregando
            val corLinha = Color(CoresLinha.argbDaSelecao(linha, indice, escuro))
            val filtrada = state.filtroLinhaId == linha.chaveId
            val esmaecida = state.filtroLinhaId != null && !filtrada
            val rotulo = rotuloChip(linha)
            // semantics{} nao e escopo @Composable: o texto sai antes.
            val descricao = descricaoChip(rotulo, contagem, carregando, filtrada)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .alpha(if (esmaecida) .40f else 1f)
                    .heightIn(min = if (fonteGrande) 44.dp else 36.dp)
                    .clip(RioBusShape.chip)
                    .background(tokens.chipSurface)
                    .then(
                        if (filtrada) Modifier.border(BordaCartao, tokens.onHeaderSurface, RioBusShape.chip)
                        else Modifier
                    )
                    .combinedClickable(
                        role = Role.Tab,
                        onClick = { onFiltro(linha) },
                        onLongClick = { onRemover(linha) }
                    )
                    .semantics(mergeDescendants = true) { contentDescription = descricao }
                    .padding(start = 5.dp, end = 9.dp)
            ) {
                LinhaBadge(
                    texto = rotulo,
                    cor = if (vazio) tokens.badgeNeutroHeader else corLinha,
                    corTexto = if (vazio) tokens.onHeaderSecondary else Color(CoresLinha.textoSobre(corLinha.toArgb())),
                    estilo = RioBusType.badgeChip,
                    larguraMinima = 40.dp,
                    altura = 26.dp
                )
                Spacer(Modifier.width(7.dp))
                if (carregando) {
                    BarraShimmer(cor = tokens.onHeaderSurface, modifier = Modifier.width(18.dp))
                } else {
                    Text(
                        contagem.toString(),
                        style = RioBusType.contagemChip,
                        color = if (vazio) tokens.onHeaderSecondary else tokens.onHeaderSurface,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun ChipTodas(
    total: Int,
    carregando: Boolean,
    selecionado: Boolean,
    fonteGrande: Boolean,
    onClick: () -> Unit
) {
    val tokens = LocalRioBusTokens.current
    val rotulo = stringResource(R.string.chip_todas)
    val descricao = if (carregando) {
        stringResource(R.string.chip_todas_buscando)
    } else {
        pluralStringResource(R.plurals.chip_todas_descricao, total, total)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .heightIn(min = if (fonteGrande) 44.dp else 36.dp)
            .defaultMinSize(minWidth = 48.dp)
            .clip(RioBusShape.chip)
            .background(tokens.chipSurface)
            .then(
                if (selecionado) Modifier.border(BordaCartao, tokens.onHeaderSurface, RioBusShape.chip)
                else Modifier
            )
            .combinedClickable(role = Role.Tab, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = descricao }
            .padding(horizontal = 12.dp)
    ) {
        Text(rotulo, style = RioBusType.rotuloTodas, color = tokens.onHeaderSurface, maxLines = 1)
        Spacer(Modifier.width(7.dp))
        if (carregando) {
            BarraShimmer(cor = tokens.onHeaderSurface, modifier = Modifier.width(18.dp))
        } else {
            Text(total.toString(), style = RioBusType.contagemChip, color = tokens.onHeaderSecondary, maxLines = 1)
        }
    }
}

internal fun rotuloChip(linha: LinhaSelecionada): String =
    if (linha is LinhaSelecionada.Brt && linha.codigo == null) "BRT" else linha.rotulo

/**
 * Descrição acessível do chip. É `@Composable` porque `semantics{}` não é
 * escopo de composição — quem chama resolve o texto antes de entrar no modifier.
 */
@Composable
private fun descricaoChip(
    rotulo: String,
    contagem: Int,
    carregando: Boolean,
    filtrada: Boolean
): String {
    val situacao = when {
        carregando -> stringResource(R.string.chip_buscando)
        contagem == 0 -> stringResource(R.string.chip_sem_veiculos)
        else -> pluralStringResource(R.plurals.chip_no_ar, contagem, contagem)
    }
    val acao = stringResource(
        if (filtrada) R.string.chip_acao_filtrada else R.string.chip_acao_normal
    )
    return stringResource(R.string.chip_descricao, rotulo, situacao, acao)
}

internal fun contagemDoChip(linha: LinhaSelecionada, veiculos: Collection<Veiculo>): Int =
    veiculos.count { veiculo -> linha.corresponde(veiculo) }
