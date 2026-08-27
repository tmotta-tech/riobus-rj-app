package br.com.riobusrj.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import br.com.riobusrj.R
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.ui.theme.LocalRioBusEscuro
import br.com.riobusrj.ui.theme.LocalRioBusTokens
import br.com.riobusrj.ui.theme.RioBusType
import br.com.riobusrj.util.CoresLinha
import java.text.Normalizer

enum class SeletorModo { LINHAS, OPCOES }

internal data class ItemBusca(
    val sel: LinhaSelecionada,
    val titulo: String,
    val subtitulo: String,
    val cor: Color,
    /** Código digitado que não existe no catálogo — item pontilhado. */
    val foraDoCatalogo: Boolean = false
)

internal data class SecaoBusca(val nome: String, val itens: List<ItemBusca>)
internal data class RotulosBusca(
    val brt: String, val municipal: String, val intermunicipal: String,
    val brtTodos: String, val brtTodosDescricao: String
)

/** Limite de linhas acompanhadas ao mesmo tempo (mostrado no contador). */
private const val MAX_LINHAS = 10

internal fun normalizarTermoBusca(valor: String): String =
    Normalizer.normalize(valor.trim().uppercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

/**
 * Folha do seletor de linhas (telas 4a/4b) e do painel de opções (6c/7c).
 * São a mesma folha em dois modos porque as opções pertencem ao ato de
 * escolher linhas — separá-las em outra tela esconderia o catálogo.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeletorLinhasSheet(
    state: UiState,
    onAlternar: (LinhaSelecionada) -> Unit,
    onBaixarGtfs: (confirmado: Boolean) -> Unit,
    onLimparAvisoGtfs: () -> Unit,
    onDefinirIntervalo: (Int) -> Unit = {},
    onDefinirTema: () -> Unit = {},
    onAlternarOcultarInativos: () -> Unit = {},
    onAlternarMostrarNomes: () -> Unit = {},
    onAbrirGuia: (LinhaSelecionada) -> Unit = {},
    modoInicial: SeletorModo = SeletorModo.LINHAS,
    onFechar: () -> Unit
) {
    val tokens = LocalRioBusTokens.current
    var modo by remember(modoInicial) { mutableStateOf(modoInicial) }
    var busca by remember { mutableStateOf("") }
    val teclado = LocalSoftwareKeyboardController.current
    val alturaMaxima = with(LocalDensity.current) {
        (LocalWindowInfo.current.containerSize.height * if (modo == SeletorModo.LINHAS) .89f else .85f).toDp()
    }
    val selecionadasChaves = state.selecionadas.map { it.chaveId }.toSet()
    val rotulos = RotulosBusca(
        stringResource(R.string.seletor_sec_brt), stringResource(R.string.seletor_sec_municipal),
        stringResource(R.string.seletor_sec_intermunicipal), stringResource(R.string.seletor_brt_todos),
        stringResource(R.string.seletor_brt_todos_desc)
    )
    val corSppo = MaterialTheme.colorScheme.primary
    val corBrt = MaterialTheme.colorScheme.secondary
    val secoes = remember(busca, state.rotasGtfs, corSppo, corBrt, rotulos) {
        montarSecoes(busca, state, corSppo, corBrt, rotulos)
    }

    if (state.confirmarGtfsRedeMedida) {
        AlertDialog(
            onDismissRequest = onLimparAvisoGtfs,
            title = { Text(stringResource(R.string.seletor_download_titulo)) },
            text = { Text(stringResource(R.string.seletor_download_mensagem)) },
            confirmButton = {
                TextButton(onClick = { onLimparAvisoGtfs(); onBaixarGtfs(true) }) {
                    Text(stringResource(R.string.seletor_baixar))
                }
            },
            dismissButton = {
                TextButton(onClick = onLimparAvisoGtfs) { Text(stringResource(R.string.seletor_agora_nao)) }
            }
        )
    }

    ModalBottomSheet(
        onDismissRequest = onFechar,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = tokens.sheet,
        shape = RioBusShape.folha,
        dragHandle = { AlcaFolha() }
    ) {
        Column(Modifier.fillMaxWidth().height(alturaMaxima).navigationBarsPadding()) {
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 14.dp)
                    .semantics { heading() }
            ) {
                Text(
                    stringResource(
                        if (modo == SeletorModo.LINHAS) R.string.acao_escolher_linhas
                        else R.string.seletor_opcoes
                    ),
                    style = RioBusType.tituloFolha,
                    color = tokens.ink,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    if (modo == SeletorModo.LINHAS) {
                        "${state.selecionadas.size} / $MAX_LINHAS"
                    } else {
                        "${state.selecionadas.size} linhas acompanhadas"
                    },
                    style = RioBusType.contador,
                    color = tokens.textSecondary
                )
            }
            if (modo == SeletorModo.LINHAS) {
                ConteudoLinhas(
                    state = state,
                    busca = busca,
                    onBusca = { busca = it.take(40) },
                    teclado = teclado,
                    secoes = secoes,
                    selecionadasChaves = selecionadasChaves,
                    onAlternar = onAlternar,
                    onAbrirGuia = onAbrirGuia,
                    onAbrirOpcoes = { modo = SeletorModo.OPCOES },
                    onFechar = onFechar
                )
            } else {
                ConteudoOpcoes(
                    state = state,
                    onBaixarGtfs = { onBaixarGtfs(false) },
                    onDefinirIntervalo = onDefinirIntervalo,
                    onDefinirTema = onDefinirTema,
                    onAlternarOcultarInativos = onAlternarOcultarInativos,
                    onAlternarMostrarNomes = onAlternarMostrarNomes,
                    onVoltar = { modo = SeletorModo.LINHAS },
                    onFechar = onFechar
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.ConteudoLinhas(
    state: UiState,
    busca: String,
    onBusca: (String) -> Unit,
    teclado: androidx.compose.ui.platform.SoftwareKeyboardController?,
    secoes: List<SecaoBusca>,
    selecionadasChaves: Set<String>,
    onAlternar: (LinhaSelecionada) -> Unit,
    onAbrirGuia: (LinhaSelecionada) -> Unit,
    onAbrirOpcoes: () -> Unit,
    onFechar: () -> Unit
) {
    val tokens = LocalRioBusTokens.current
    val escuro = LocalRioBusEscuro.current

    if (state.selecionadas.isNotEmpty()) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
        ) {
            itemsIndexed(state.selecionadas, key = { _, it -> it.chaveId }) { indice, sel ->
                val cor = Color(CoresLinha.argbDaSelecao(sel, indice, escuro))
                ChipAcompanhada(
                    rotulo = textoBadge(sel),
                    cor = cor,
                    onAbrir = { onAbrirGuia(sel) },
                    onRemover = { onAlternar(sel) }
                )
            }
        }
    }

    CampoBusca(
        valor = busca,
        onValor = onBusca,
        onBuscar = { teclado?.hide() },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
    )

    if (state.avisoGtfs != null) {
        TextoSecundario(
            state.avisoGtfs.texto(LocalContext.current),
            cor = tokens.textSecondary,
            linhas = 2,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
        )
    }
    if (secoes.isEmpty() && busca.isNotBlank()) {
        TextoSecundario(
            stringResource(R.string.seletor_sem_resultado, busca),
            estilo = RioBusType.corpo,
            linhas = 2,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp)
        )
    }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.weight(1f).padding(horizontal = 16.dp)
    ) {
        secoes.forEach { secao ->
            item(key = "titulo-${secao.nome}") { CabecalhoGrupo(secao.nome) }
            items(secao.itens, key = { it.sel.chaveId }) { item ->
                ItemLinha(item, state, selecionadasChaves, onAlternar)
            }
        }
    }

    RodapeFolha(
        icone = Icons.Default.ExpandMore,
        rotulo = stringResource(R.string.seletor_opcoes),
        dica = "catálogo · atualização · tema",
        onAcao = onAbrirOpcoes,
        onConcluir = onFechar
    )
}

/** Chip de linha já acompanhada, com o ✕ que remove. */
@Composable
private fun ChipAcompanhada(
    rotulo: String,
    cor: Color,
    onAbrir: () -> Unit,
    onRemover: () -> Unit
) {
    val tokens = LocalRioBusTokens.current
    Surface(
        onClick = onAbrir,
        color = tokens.card,
        shape = RioBusShape.chip,
        border = BorderStroke(BordaCartao, tokens.border),
        modifier = Modifier.height(40.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp)) {
            LinhaBadge(
                texto = rotulo,
                cor = cor,
                corTexto = Color(CoresLinha.textoSobre(cor.toArgb())),
                estilo = if (rotulo.length > 4) RioBusType.badgeChipLongo else RioBusType.badgeChip,
                larguraMinima = if (rotulo.length > 4) 54.dp else 52.dp,
                altura = 26.dp
            )
            // semantics{} nao e escopo @Composable: o texto sai antes.
            val descricaoRemover = stringResource(R.string.acao_remover_linha, rotulo)
            Icon(
                Icons.Default.Close,
                null,
                tint = tokens.textSecondary,
                modifier = Modifier
                    .size(32.dp)
                    .clickable(onClick = onRemover)
                    .padding(9.dp)
                    .semantics { contentDescription = descricaoRemover }
            )
        }
    }
}

/** Campo de busca de 52 dp; a borda escurece quando ganha foco. */
@Composable
private fun CampoBusca(
    valor: String,
    onValor: (String) -> Unit,
    onBuscar: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalRioBusTokens.current
    val interacao = remember { MutableInteractionSource() }
    val focado by interacao.collectIsFocusedAsState()
    Surface(
        color = tokens.card,
        shape = RioBusShape.cartao,
        border = BorderStroke(BordaCartao, if (focado) tokens.borderStrong else tokens.border),
        modifier = modifier.height(52.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 14.dp)) {
            Icon(Icons.Default.Search, null, tint = tokens.ink, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (valor.isEmpty()) {
                    Text(
                        stringResource(R.string.seletor_busca_placeholder),
                        style = RioBusType.corpo,
                        color = tokens.textMuted
                    )
                }
                BasicTextField(
                    value = valor,
                    onValueChange = onValor,
                    singleLine = true,
                    interactionSource = interacao,
                    textStyle = RioBusType.corpo.copy(color = tokens.ink),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.tertiary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onBuscar() }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (valor.isNotEmpty()) {
                Icon(
                    Icons.Default.Close,
                    null,
                    tint = tokens.textSecondary,
                    modifier = Modifier
                        .size(36.dp)
                        .clickable { onValor("") }
                        .padding(8.dp)
                        .semantics { contentDescription = "Limpar busca" }
                )
            }
        }
    }
}

/**
 * Item do catálogo. Acompanhada = badge na cor da linha e borda da mesma cor;
 * fora do catálogo = borda pontilhada, porque é um palpite do usuário.
 */
@Composable
private fun ItemLinha(
    item: ItemBusca,
    state: UiState,
    selecionadasChaves: Set<String>,
    onAlternar: (LinhaSelecionada) -> Unit
) {
    val tokens = LocalRioBusTokens.current
    val escuro = LocalRioBusEscuro.current
    val marcada = item.sel.chaveId in selecionadasChaves
    val indice = state.selecionadas.indexOfFirst { it.chaveId == item.sel.chaveId }
    val cor = if (marcada) Color(CoresLinha.argbDaSelecao(item.sel, indice, escuro)) else tokens.badgeNeutro
    val corTextoBadge = if (marcada) Color(CoresLinha.textoSobre(cor.toArgb())) else tokens.ink
    val subtitulo = when {
        marcada && item.subtitulo.isBlank() -> "acompanhando"
        marcada -> "acompanhando · ${item.subtitulo}"
        else -> item.subtitulo
    }

    val base = Modifier
        .fillMaxWidth()
        .selectable(selected = marcada, role = Role.Checkbox, onClick = { onAlternar(item.sel) })

    Surface(
        color = tokens.card,
        shape = RioBusShape.cartao,
        border = if (item.foraDoCatalogo) null else {
            BorderStroke(BordaCartao, if (marcada) cor else tokens.border)
        },
        modifier = if (item.foraDoCatalogo) base.bordaPontilhada(tokens.textMuted) else base
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 11.dp, bottom = 11.dp)
        ) {
            LinhaBadge(
                texto = textoBadge(item.sel),
                cor = cor,
                corTexto = corTextoBadge,
                shape = RioBusShape.badgeLista,
                estilo = RioBusType.badgeLista,
                larguraMinima = 52.dp,
                altura = 34.dp
            )
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(item.titulo, style = RioBusType.tituloItem, color = tokens.ink, maxLines = 1)
                TextoSecundario(subtitulo)
            }
            Icon(
                if (marcada) Icons.Default.CheckCircle else Icons.Default.AddCircleOutline,
                contentDescription = stringResource(
                    if (marcada) R.string.seletor_remover else R.string.seletor_adicionar
                ),
                tint = if (marcada) cor else tokens.textMuted,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

/** Borda tracejada de 1,5 dp no raio do cartão. */
private fun Modifier.bordaPontilhada(cor: Color): Modifier = this.drawBehind {
    val traco = 1.5.dp.toPx()
    drawRoundRect(
        color = cor,
        style = Stroke(
            width = traco,
            pathEffect = PathEffect.dashPathEffect(
                floatArrayOf(4.dp.toPx(), 3.dp.toPx()), 0f
            )
        ),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(14.dp.toPx())
    )
}

@Composable
private fun ColumnScope.ConteudoOpcoes(
    state: UiState,
    onBaixarGtfs: () -> Unit,
    onDefinirIntervalo: (Int) -> Unit,
    onDefinirTema: () -> Unit,
    onAlternarOcultarInativos: () -> Unit,
    onAlternarMostrarNomes: () -> Unit,
    onVoltar: () -> Unit,
    onFechar: () -> Unit
) {
    val tokens = LocalRioBusTokens.current
    val escuro = LocalRioBusEscuro.current
    val total = state.rotasGtfs.size

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.weight(1f).padding(horizontal = 16.dp)
    ) {
        item {
            CartaoOpcao(
                titulo = "Catálogo de linhas",
                subtitulo = "$total linhas" + (state.gtfsIdadeDias?.let { " · atualizado há $it dias" } ?: ""),
                estiloSubtitulo = RioBusType.monoCorpo,
                leading = { Icon(Icons.Default.CloudDownload, null, tint = tokens.textSecondary, modifier = Modifier.size(22.dp)) },
                trailing = {
                    BotaoCompacto(
                        texto = if (state.baixandoGtfs) "Atualizando…" else "Atualizar",
                        onClick = onBaixarGtfs,
                        habilitado = !state.baixandoGtfs
                    )
                }
            )
        }
        item {
            CartaoOpcao(
                titulo = "Mostrar nomes das linhas",
                subtitulo = "rótulo ao lado de cada ônibus",
                trailing = {
                    InterruptorRioBus(
                        ligado = state.mostrarNomes,
                        onAlternar = onAlternarMostrarNomes,
                        descricao = "Mostrar nomes das linhas"
                    )
                }
            )
        }
        item {
            CartaoOpcao(
                titulo = "Ocultar ônibus parados",
                subtitulo = "sem movimento há mais de 5 min",
                trailing = {
                    InterruptorRioBus(
                        ligado = state.ocultarInativos,
                        onAlternar = onAlternarOcultarInativos,
                        descricao = "Ocultar ônibus parados"
                    )
                }
            )
        }
        item { CartaoIntervalo(state.intervaloAtualizacaoSegundos, onDefinirIntervalo) }
        item {
            CartaoOpcao(
                titulo = "Tema",
                subtitulo = when (state.tema) {
                    "claro" -> "claro"
                    "escuro" -> "escuro"
                    else -> "seguindo o sistema · ${if (escuro) "escuro" else "claro"}"
                },
                onClick = onDefinirTema,
                trailing = { Icon(Icons.Default.ChevronRight, null, tint = tokens.textSecondary, modifier = Modifier.size(20.dp)) }
            )
        }
    }

    RodapeFolha(
        icone = Icons.Default.ExpandLess,
        rotulo = "Recolher opções",
        dica = null,
        onAcao = onVoltar,
        onConcluir = onFechar
    )
}

@Composable
private fun CartaoOpcao(
    titulo: String,
    subtitulo: String,
    trailing: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    estiloSubtitulo: androidx.compose.ui.text.TextStyle = RioBusType.corpoPequeno,
    leading: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    val tokens = LocalRioBusTokens.current
    CartaoRioBus(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 13.dp)
        ) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(titulo, style = RioBusType.tituloOpcao, color = tokens.ink, maxLines = 1)
                TextoSecundario(subtitulo, estilo = estiloSubtitulo, linhas = 2)
            }
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

@Composable
private fun CartaoIntervalo(intervalo: Int, onDefinir: (Int) -> Unit) {
    val tokens = LocalRioBusTokens.current
    val corAtiva = MaterialTheme.colorScheme.tertiary
    val corTextoAtivo = MaterialTheme.colorScheme.onTertiary
    CartaoRioBus(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 13.dp)) {
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.fillMaxWidth()) {
                Text("Intervalo de atualização", style = RioBusType.tituloOpcao, color = tokens.ink, modifier = Modifier.weight(1f))
                Text("mais rápido gasta mais dados", style = RioBusType.contador, color = tokens.textSecondary, maxLines = 1)
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(15, 30, 60).forEach { segundos ->
                    val ativo = intervalo == segundos
                    Surface(
                        color = if (ativo) corAtiva else tokens.surfaceMap,
                        shape = RioBusShape.botaoPequeno,
                        border = if (ativo) null else BorderStroke(BordaCartao, tokens.border),
                        onClick = { onDefinir(segundos) },
                        modifier = Modifier.weight(1f).height(38.dp).semantics {
                            contentDescription = "Atualizar a cada $segundos segundos"
                        }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                "$segundos s",
                                style = RioBusType.monoSegmento,
                                color = if (ativo) corTextoAtivo else tokens.textSecondary
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Interruptor de 46 × 27 com botão de 21 dp, ligado na cor de destaque. */
@Composable
private fun InterruptorRioBus(ligado: Boolean, onAlternar: () -> Unit, descricao: String) {
    val tokens = LocalRioBusTokens.current
    val escuro = LocalRioBusEscuro.current
    val corTrilha = if (ligado) {
        MaterialTheme.colorScheme.tertiary
    } else if (escuro) {
        Color(0x24FFFFFF)
    } else {
        tokens.ink.copy(alpha = .16f)
    }
    Box(
        Modifier
            .size(width = 46.dp, height = 27.dp)
            .background(corTrilha, CircleShape)
            .clickable(onClick = onAlternar)
            .semantics {
                contentDescription = if (ligado) "$descricao, ligado" else "$descricao, desligado"
                role = Role.Switch
            },
        contentAlignment = if (ligado) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(Modifier.padding(horizontal = 3.dp).size(21.dp).background(Color.White, CircleShape))
    }
}

/** Rodapé fixo das duas folhas: linha de ação + botão Concluir. */
@Composable
private fun RodapeFolha(
    icone: androidx.compose.ui.graphics.vector.ImageVector,
    rotulo: String,
    dica: String?,
    onAcao: () -> Unit,
    onConcluir: () -> Unit
) {
    val tokens = LocalRioBusTokens.current
    Column {
        Box(Modifier.fillMaxWidth().height(1.dp).background(tokens.divider))
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 18.dp)) {
            LinhaAcao(icone = icone, rotulo = rotulo, dica = dica, onClick = onAcao)
            Spacer(Modifier.height(4.dp))
            BotaoPrimario(
                texto = stringResource(R.string.seletor_concluir),
                onClick = onConcluir,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

private fun textoBadge(sel: LinhaSelecionada): String =
    if (sel is LinhaSelecionada.Brt && sel.codigo == null) "TODOS" else sel.rotulo

internal fun montarSecoes(
    busca: String,
    state: UiState,
    corSppo: Color,
    corBrt: Color,
    rotulos: RotulosBusca
): List<SecaoBusca> {
    val q = normalizarTermoBusca(busca)
    val secoes = mutableListOf<SecaoBusca>()

    val brtVisivel = q.isBlank() || "BRT".contains(q) || q.startsWith("BRT") ||
        "TRANSOESTE TRANSCARIOCA TRANSOLIMPICA".contains(q)
    val itensBrt = mutableListOf<ItemBusca>()
    if (brtVisivel) itensBrt += ItemBusca(LinhaSelecionada.Brt(), rotulos.brtTodos, rotulos.brtTodosDescricao, corBrt)
    val codigoBrt = q.removePrefix("BRT").trim()
    if (codigoBrt.isNotBlank() && codigoBrt.length <= 4 && codigoBrt.all { it.isDigit() }) {
        itensBrt += ItemBusca(
            LinhaSelecionada.Brt(codigoBrt), "BRT linha $codigoBrt",
            "Somente veículos do BRT $codigoBrt", corBrt
        )
    }
    if (itensBrt.isNotEmpty()) secoes += SecaoBusca(rotulos.brt, itensBrt)

    val municipais = state.rotasGtfs.entries
        .filter { q.isBlank() || normalizarTermoBusca(it.key).startsWith(q) || normalizarTermoBusca(it.value).contains(q) }
        .sortedBy { it.key }
        .let { if (q.isBlank()) it else it.take(30) }
    val itensMunicipais = municipais
        .map { (cod, nome) -> ItemBusca(LinhaSelecionada.Sppo(cod), nome, "linha $cod", corSppo) }
        .toMutableList()
    val pareceCodigo = q.isNotBlank() && q.length <= 12 && q.none { it.isWhitespace() }
    if (pareceCodigo && municipais.none { it.key == q }) {
        itensMunicipais += ItemBusca(
            sel = LinhaSelecionada.Sppo(q),
            titulo = "Acompanhar linha \"$q\"",
            subtitulo = if (state.rotasGtfs.isEmpty()) {
                "Nomes disponíveis após baixar o catálogo (Opções)"
            } else {
                "Código fora do catálogo"
            },
            cor = corSppo,
            foraDoCatalogo = true
        )
    }
    if (itensMunicipais.isNotEmpty()) secoes += SecaoBusca(rotulos.municipal, itensMunicipais)

    return secoes
}
