package br.com.riobusrj.ui

import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import br.com.riobusrj.R
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.ui.theme.LocalRioBusEscuro
import br.com.riobusrj.ui.theme.LocalRioBusTokens
import br.com.riobusrj.ui.theme.RioBusType
import br.com.riobusrj.util.CoresLinha

/** Filtros por sistema do topo do seletor. */
internal enum class FiltroSistema { TODAS, MUNICIPAL, BRT, INTERMUNICIPAL }

internal fun FiltroSistema.aceita(sel: LinhaSelecionada): Boolean = when (this) {
    FiltroSistema.TODAS -> true
    FiltroSistema.MUNICIPAL -> sel is LinhaSelecionada.Sppo
    FiltroSistema.BRT -> sel is LinhaSelecionada.Brt
    FiltroSistema.INTERMUNICIPAL -> sel is LinhaSelecionada.Detro
}

/** Aplica o filtro de sistema às seções do catálogo, descartando as que esvaziam. */
internal fun filtrarSecoes(secoes: List<SecaoBusca>, filtro: FiltroSistema): List<SecaoBusca> =
    if (filtro == FiltroSistema.TODAS) secoes
    else secoes.mapNotNull { secao ->
        secao.itens.filter { filtro.aceita(it.sel) }.takeIf { it.isNotEmpty() }?.let { secao.copy(itens = it) }
    }

/**
 * Onde destacar o termo buscado dentro do título, ignorando acento e caixa.
 * Só devolve faixa quando a normalização preserva o tamanho do texto — senão
 * os índices do texto normalizado não valeriam no original.
 */
internal fun faixaDestaque(titulo: String, busca: String): IntRange? {
    val q = normalizarTermoBusca(busca)
    if (q.isBlank()) return null
    val normalizado = normalizarTermoBusca(titulo)
    if (normalizado.length != titulo.trim().length) return null
    val deslocamento = titulo.indexOf(titulo.trim())
    val inicio = normalizado.indexOf(q)
    if (inicio < 0) return null
    return (inicio + deslocamento) until (inicio + deslocamento + q.length)
}

/** Título legível de uma linha já conhecida (favoritas, perto de você). */
internal fun tituloDaLinha(sel: LinhaSelecionada, rotasGtfs: Map<String, String>, rotulos: RotulosBusca): String =
    when (sel) {
        is LinhaSelecionada.Sppo -> rotasGtfs[sel.codigo.uppercase()] ?: rotulos.linha(sel.codigo)
        is LinhaSelecionada.Detro -> sel.nome.takeIf { it.isNotBlank() }?.let(::nomeLegivel) ?: rotulos.linha(sel.codigo)
        is LinhaSelecionada.Brt -> sel.codigo?.let(rotulos.brtLinha) ?: rotulos.brtTodos
    }

/**
 * Seletor de linhas em tela cheia (rodada 4, 11a–11d). Substitui a folha
 * inferior: busca por número, destino ou bairro, filtros por sistema, o quadro
 * "No mapa" com as escolhidas e grupos Favoritas e Perto de você.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TelaSeletorLinhas(
    state: UiState,
    onAlternar: (LinhaSelecionada) -> Unit,
    onFechar: () -> Unit,
    onAbrirGuia: (LinhaSelecionada) -> Unit = {},
    mostrarPerto: Boolean = false
) {
    BackHandler(onBack = onFechar)
    val tokens = LocalRioBusTokens.current
    var busca by rememberSaveable { mutableStateOf("") }
    var filtro by rememberSaveable { mutableStateOf(FiltroSistema.TODAS) }
    val teclado = LocalSoftwareKeyboardController.current

    val recursos = LocalResources.current
    val rotulos = remember(recursos) { rotulosBusca(recursos) }
    val secoesCatalogo = remember(busca, state.catalogoDetro, state.rotasGtfs, rotulos) {
        montarSecoes(busca, state, tokens.ink, tokens.ink, tokens.ink, rotulos)
    }
    val secoes = remember(secoesCatalogo, filtro) { filtrarSecoes(secoesCatalogo, filtro) }
    // Índice de cor de cada linha marcada; o item recebe só o número, não o estado inteiro.
    val indicesSelecionadas = remember(state.selecionadas) {
        state.selecionadas.withIndex().associate { (i, linha) -> linha.chaveId to i }
    }
    val noLimite = state.selecionadas.size >= LIMITE_LINHAS_ACOMPANHADAS
    val semBusca = busca.isBlank()

    val favoritas = remember(state.favoritas, state.rotasGtfs, rotulos, filtro) {
        state.favoritas.filter { filtro.aceita(it) }.map { sel ->
            ItemBusca(sel, tituloDaLinha(sel, state.rotasGtfs, rotulos), "", tokens.ink)
        }
    }
    val perto = remember(state.linhasPerto, state.rotasGtfs, rotulos, filtro, mostrarPerto) {
        if (!mostrarPerto) emptyList()
        else state.linhasPerto.map { LinhaSelecionada.Sppo(it) }.filter { filtro.aceita(it) }.map { sel ->
            ItemBusca(sel, tituloDaLinha(sel, state.rotasGtfs, rotulos), "", tokens.ink)
        }
    }

    Surface(color = tokens.tela, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            BarraTopoTela(stringResource(R.string.acao_escolher_linhas), onVoltar = onFechar)
            CampoBuscaLinhas(
                valor = busca,
                onValor = { busca = it.take(40) },
                onBuscar = { teclado?.hide() },
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
            )
            PilulasSistema(filtro = filtro, onFiltro = { filtro = it })

            val rotuloFavoritas = stringResource(R.string.seletor_favoritas)
            val dicaFavoritas = stringResource(R.string.seletor_favoritas_dica)
            val rotuloPerto = stringResource(R.string.seletor_perto)
            val dicaPerto = stringResource(R.string.seletor_perto_dica)
            val dicaResultados = pluralResultados(secoes)
            val linha: @Composable (ItemBusca, String) -> Unit = { item, termo ->
                LinhaSeletor(
                    item = item,
                    busca = termo,
                    indice = indicesSelecionadas[item.sel.chaveId] ?: -1,
                    marcada = item.sel.chaveId in indicesSelecionadas,
                    noLimite = noLimite,
                    onAlternar = onAlternar
                )
            }
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 14.dp),
                modifier = Modifier.weight(1f).fillMaxWidth()
            ) {
                if (semBusca && state.selecionadas.isNotEmpty()) {
                    item(key = "no-mapa") {
                        QuadroNoMapa(
                            selecionadas = state.selecionadas,
                            noLimite = noLimite,
                            onAbrir = onAbrirGuia,
                            onRemover = onAlternar
                        )
                    }
                }
                if (state.avisoGtfs != null) {
                    item(key = "aviso-gtfs") {
                        TextoSecundario(
                            state.avisoGtfs.texto(LocalContext.current),
                            linhas = 2,
                            modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 14.dp)
                        )
                    }
                }
                if (semBusca) {
                    grupoLinhas("favoritas", rotuloFavoritas, Icons.Default.Star, dicaFavoritas, favoritas, "", linha)
                    grupoLinhas("perto", rotuloPerto, Icons.Default.NearMe, dicaPerto, perto, "", linha)
                }
                if (secoes.isEmpty() && !semBusca) {
                    item(key = "sem-resultado") {
                        TextoSecundario(
                            stringResource(R.string.seletor_sem_resultado, busca),
                            estilo = RioBusType.corpo,
                            linhas = 2,
                            modifier = Modifier.padding(horizontal = 2.dp, vertical = 14.dp)
                        )
                    }
                }
                secoes.forEach { secao ->
                    grupoLinhas(
                        chave = "secao-${secao.nome}",
                        titulo = secao.nome,
                        icone = Icons.Default.DirectionsBus,
                        dica = if (semBusca) null else dicaResultados[secao.nome],
                        itens = secao.itens,
                        busca = busca,
                        linha = linha
                    )
                }
            }

            RodapeVerNoMapa(quantidade = state.selecionadas.size, onClick = onFechar)
        }
    }
}

/** Busca de 52 dp, raio 14. Vazia mostra o microfone; com texto, limpar. */
@Composable
private fun CampoBuscaLinhas(
    valor: String,
    onValor: (String) -> Unit,
    onBuscar: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalRioBusTokens.current
    val context = LocalContext.current
    val promptVoz = stringResource(R.string.seletor_busca_voz_prompt)
    val intentVoz = remember(promptVoz) {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_PROMPT, promptVoz)
        }
    }
    val vozDisponivel = remember { intentVoz.resolveActivity(context.packageManager) != null }
    val lancadorVoz = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(onValor)
    }
    val forma = RoundedCornerShape(14.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(tokens.card, forma)
            .border(BordaCartao, tokens.border, forma)
            .padding(start = 14.dp, end = 6.dp)
    ) {
        Icon(Icons.Default.Search, null, tint = tokens.textSecondary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (valor.isEmpty()) {
                Text(
                    stringResource(R.string.seletor_busca_placeholder),
                    style = RioBusType.busca.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
                    color = tokens.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = valor,
                onValueChange = onValor,
                singleLine = true,
                textStyle = RioBusType.busca.copy(color = tokens.ink),
                cursorBrush = SolidColor(tokens.ink),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onBuscar() }),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (valor.isNotEmpty()) {
            BotaoIconeBusca(Icons.Default.Close, stringResource(R.string.busca_limpar)) { onValor("") }
        } else if (vozDisponivel) {
            BotaoIconeBusca(Icons.Default.Mic, stringResource(R.string.seletor_busca_voz)) {
                runCatching { lancadorVoz.launch(intentVoz) }
            }
        }
    }
}

@Composable
private fun BotaoIconeBusca(icone: androidx.compose.ui.graphics.vector.ImageVector, descricao: String, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = descricao }
    ) {
        Icon(icone, null, tint = LocalRioBusTokens.current.textSecondary, modifier = Modifier.size(21.dp))
    }
}

/** Pílulas de 34 dp: Todas · Ônibus do Rio · BRT · Intermunicipais. A ativa em `ink`. */
@Composable
private fun PilulasSistema(filtro: FiltroSistema, onFiltro: (FiltroSistema) -> Unit) {
    val tokens = LocalRioBusTokens.current
    val rotulos = mapOf(
        FiltroSistema.TODAS to stringResource(R.string.seletor_filtro_todas),
        FiltroSistema.MUNICIPAL to stringResource(R.string.seletor_filtro_municipal),
        FiltroSistema.BRT to stringResource(R.string.seletor_filtro_brt),
        FiltroSistema.INTERMUNICIPAL to stringResource(R.string.seletor_filtro_intermunicipal)
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
    ) {
        FiltroSistema.entries.forEach { opcao ->
            val ativa = opcao == filtro
            val forma = RoundedCornerShape(17.dp)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .selectable(selected = ativa, role = Role.Tab, onClick = { onFiltro(opcao) })
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .height(34.dp)
                        .background(if (ativa) tokens.ink else tokens.card, forma)
                        .then(if (ativa) Modifier else Modifier.border(BordaCartao, tokens.border, forma))
                        .padding(horizontal = 13.dp)
                ) {
                    Text(
                        rotulos.getValue(opcao),
                        style = RioBusType.pilula,
                        color = if (ativa) tokens.tela else tokens.ink,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Quadro "No mapa": medidor de 10 vagas, contador e as escolhidas como fichas
 * de 36 dp. No limite o medidor fica âmbar e aparece o aviso.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuadroNoMapa(
    selecionadas: List<LinhaSelecionada>,
    noLimite: Boolean,
    onAbrir: (LinhaSelecionada) -> Unit,
    onRemover: (LinhaSelecionada) -> Unit
) {
    val tokens = LocalRioBusTokens.current
    val escuro = LocalRioBusEscuro.current
    CartaoGrupo {
        Column(Modifier.padding(12.dp)) {
            val descricaoMedidor = stringResource(
                R.string.seletor_medidor_desc, selecionadas.size, LIMITE_LINHAS_ACOMPANHADAS
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp)
                    .semantics(mergeDescendants = true) { contentDescription = descricaoMedidor }
            ) {
                Text(
                    stringResource(R.string.seletor_no_mapa).uppercase(),
                    style = RioBusType.rotuloSecao,
                    color = tokens.textMuted
                )
                Spacer(Modifier.width(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.weight(1f)) {
                    repeat(LIMITE_LINHAS_ACOMPANHADAS) { i ->
                        val cheia = i < selecionadas.size
                        Box(
                            Modifier
                                .weight(1f)
                                .height(5.dp)
                                .background(
                                    when {
                                        !cheia -> tokens.cardAlt
                                        noLimite -> tokens.avisoTexto
                                        else -> tokens.ink
                                    },
                                    RoundedCornerShape(3.dp)
                                )
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    "${selecionadas.size}/$LIMITE_LINHAS_ACOMPANHADAS",
                    style = RioBusType.contagemChip,
                    color = tokens.ink
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                selecionadas.forEachIndexed { indice, sel ->
                    FichaEscolhida(
                        rotulo = textoBadge(sel),
                        cor = Color(CoresLinha.argbDaSelecao(sel, indice, escuro)),
                        onAbrir = { onAbrir(sel) },
                        onRemover = { onRemover(sel) }
                    )
                }
            }
            if (noLimite) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(top = 10.dp)
                        .fillMaxWidth()
                        .background(tokens.avisoFundo, RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 9.dp)
                ) {
                    Icon(Icons.Default.Info, null, tint = tokens.avisoTexto, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        pluralStringResource(
                            R.plurals.seletor_limite_atingido, LIMITE_LINHAS_ACOMPANHADAS, LIMITE_LINHAS_ACOMPANHADAS
                        ),
                        style = RioBusType.subConfig.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
                        color = tokens.avisoTexto
                    )
                }
            }
        }
    }
}

/** Ficha de 36 dp: gota de 13 dp + código + remover em alvo de 30 × 36. */
@Composable
private fun FichaEscolhida(rotulo: String, cor: Color, onAbrir: () -> Unit, onRemover: () -> Unit) {
    val tokens = LocalRioBusTokens.current
    val escuro = LocalRioBusEscuro.current
    val forma = RoundedCornerShape(10.dp)
    val descricaoAbrir = stringResource(R.string.seletor_abrir_guia, rotulo)
    val descricaoRemover = stringResource(R.string.acao_remover_linha, rotulo)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.height(36.dp).clip(forma).background(tokens.cardAlt)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .height(36.dp)
                .clickable(onClick = onAbrir)
                .semantics(mergeDescendants = true) { contentDescription = descricaoAbrir }
                .padding(start = 8.dp)
        ) {
            Gota(
                cor = cor,
                lado = 13.dp,
                contorno = 2.dp,
                miolo = 3.dp,
                fio = if (escuro) Color.Transparent else tokens.ink.copy(alpha = .28f)
            )
            Spacer(Modifier.width(6.dp))
            Text(rotulo, style = RioBusType.badgeChip, color = tokens.ink, maxLines = 1)
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(width = 30.dp, height = 36.dp)
                .clickable(onClick = onRemover)
                .semantics { contentDescription = descricaoRemover }
        ) {
            Icon(Icons.Default.Close, null, tint = tokens.textSecondary, modifier = Modifier.size(17.dp))
        }
    }
}

@Composable
private fun pluralResultados(secoes: List<SecaoBusca>): Map<String, String> {
    val recursos = LocalResources.current
    return remember(secoes, recursos) {
        secoes.associate { it.nome to recursos.getQuantityString(R.plurals.seletor_resultados, it.itens.size, it.itens.size) }
    }
}

/**
 * Um grupo do seletor como itens da `LazyColumn`: o rótulo e depois uma linha
 * por item. O catálogo sem busca tem centenas de linhas, então cada uma é um
 * item preguiçoso que desenha o próprio trecho do cartão (cantos só na
 * primeira e na última, separador de 1 dp entre elas).
 */
private fun androidx.compose.foundation.lazy.LazyListScope.grupoLinhas(
    chave: String,
    titulo: String,
    icone: androidx.compose.ui.graphics.vector.ImageVector,
    dica: String?,
    itens: List<ItemBusca>,
    busca: String,
    linha: @Composable (ItemBusca, String) -> Unit
) {
    if (itens.isEmpty()) return
    item(key = "$chave-titulo") {
        RotuloSecao(titulo, icone = icone, dica = dica, modifier = Modifier.padding(top = 14.dp))
    }
    itemsIndexed(itens, key = { _, it -> "$chave-${it.sel.chaveId}" }) { i, item ->
        val tokens = LocalRioBusTokens.current
        Box(
            Modifier
                .trechoDeGrupo(primeiro = i == 0, ultimo = i == itens.lastIndex, fundo = tokens.card, borda = tokens.border)
        ) {
            linha(item, busca)
        }
    }
}

/** Fundo, borda de 1,5 dp e cantos de 16 dp do trecho [primeiro]..[ultimo] de um cartão de grupo. */
private fun Modifier.trechoDeGrupo(primeiro: Boolean, ultimo: Boolean, fundo: Color, borda: Color): Modifier {
    val forma = RoundedCornerShape(
        topStart = if (primeiro) 16.dp else 0.dp,
        topEnd = if (primeiro) 16.dp else 0.dp,
        bottomStart = if (ultimo) 16.dp else 0.dp,
        bottomEnd = if (ultimo) 16.dp else 0.dp
    )
    return this
        .clip(forma)
        .background(fundo)
        .drawWithContent {
            drawContent()
            val bw = BordaCartao.toPx()
            val r = 16.dp.toPx()
            val w = size.width
            val h = size.height
            val meio = bw / 2f
            val contorno = androidx.compose.ui.graphics.Path().apply {
                val topo = if (primeiro) r else 0f
                val base = if (ultimo) h - r else h
                moveTo(meio, topo); lineTo(meio, base)
                moveTo(w - meio, topo); lineTo(w - meio, base)
                if (primeiro) {
                    moveTo(meio, r)
                    arcTo(androidx.compose.ui.geometry.Rect(meio, meio, 2 * r - meio, 2 * r - meio), 180f, 90f, false)
                    lineTo(w - r, meio)
                    arcTo(androidx.compose.ui.geometry.Rect(w - 2 * r + meio, meio, w - meio, 2 * r - meio), 270f, 90f, false)
                }
                if (ultimo) {
                    moveTo(meio, h - r)
                    arcTo(androidx.compose.ui.geometry.Rect(meio, h - 2 * r + meio, 2 * r - meio, h - meio), 180f, -90f, false)
                    lineTo(w - r, h - meio)
                    arcTo(androidx.compose.ui.geometry.Rect(w - 2 * r + meio, h - 2 * r + meio, w - meio, h - meio), 90f, -90f, false)
                }
            }
            drawPath(contorno, borda, style = androidx.compose.ui.graphics.drawscope.Stroke(bw))
            if (!primeiro) {
                drawRect(borda, topLeft = androidx.compose.ui.geometry.Offset(bw, 0f), size = androidx.compose.ui.geometry.Size(w - 2 * bw, 1.dp.toPx()))
            }
        }
}

/**
 * Linha de 56 dp: badge 52 × 34, nome e o alternador de 30 dp. Sem subtítulo —
 * quantidade no ar e distância só existem depois de escolher. No limite, as
 * não escolhidas ficam a 45% e não respondem ao toque.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LinhaSeletor(
    item: ItemBusca,
    busca: String,
    indice: Int,
    marcada: Boolean,
    noLimite: Boolean,
    onAlternar: (LinhaSelecionada) -> Unit
) {
    val tokens = LocalRioBusTokens.current
    val escuro = LocalRioBusEscuro.current
    val cor = if (marcada) Color(CoresLinha.argbDaSelecao(item.sel, indice, escuro)) else tokens.cardAlt
    val corTexto = if (marcada) Color(CoresLinha.textoSobre(cor.toArgb())) else tokens.ink
    val bloqueada = !marcada && noLimite
    val titulo = tituloDestacado(item.titulo, busca, tokens.destaqueBusca)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (bloqueada) .45f else 1f)
            .selectable(
                selected = marcada,
                enabled = !bloqueada,
                role = Role.Checkbox,
                onClick = { onAlternar(item.sel) }
            )
            .heightIn(min = 56.dp)
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
    ) {
        LinhaBadge(
            texto = textoBadge(item.sel),
            cor = cor,
            corTexto = corTexto,
            shape = RoundedCornerShape(8.dp),
            estilo = RioBusType.badgeLista,
            larguraMinima = 52.dp,
            altura = 34.dp
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                titulo,
                style = RioBusType.tituloItem,
                color = tokens.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (item.foraDoCatalogo) {
                TextoSecundario(item.subtitulo, modifier = Modifier.padding(top = 3.dp))
            }
        }
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(30.dp)
                    .background(if (marcada) cor else Color.Transparent, CircleShape)
                    .border(
                        if (marcada) 2.dp else BordaCartao,
                        if (marcada) Color.White else tokens.textSecondary,
                        CircleShape
                    )
            ) {
                Icon(
                    if (marcada) Icons.Default.Check else Icons.Default.Add,
                    contentDescription = null,
                    tint = if (marcada) corTexto else tokens.ink,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

private fun tituloDestacado(titulo: String, busca: String, cor: Color): AnnotatedString {
    val faixa = faixaDestaque(titulo, busca) ?: return AnnotatedString(titulo)
    return buildAnnotatedString {
        append(titulo.substring(0, faixa.first))
        withStyle(SpanStyle(background = cor)) { append(titulo.substring(faixa.first, faixa.last + 1)) }
        append(titulo.substring(faixa.last + 1))
    }
}

/** Rodapé fixo com o botão de 54 dp que diz o resultado: "Ver 3 linhas no mapa". */
@Composable
private fun RodapeVerNoMapa(quantidade: Int, onClick: () -> Unit) {
    val tokens = LocalRioBusTokens.current
    Column(Modifier.fillMaxWidth().background(tokens.tela)) {
        SeparadorGrupo()
        Surface(
            color = tokens.botaoPrimario,
            shape = RoundedCornerShape(14.dp),
            onClick = onClick,
            modifier = Modifier
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp)
                .fillMaxWidth()
                .height(54.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                Icon(Icons.Default.Map, null, tint = tokens.onBotaoPrimario, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    if (quantidade == 0) stringResource(R.string.seletor_voltar_mapa)
                    else pluralStringResource(R.plurals.seletor_ver_no_mapa, quantidade, quantidade),
                    style = RioBusType.botaoGrande,
                    color = tokens.onBotaoPrimario,
                    maxLines = 1
                )
            }
        }
    }
}

/** Textos que [montarSecoes] e [tituloDaLinha] precisam, resolvidos uma vez. */
internal fun rotulosBusca(recursos: android.content.res.Resources) = RotulosBusca(
    brt = recursos.getString(R.string.seletor_sec_brt),
    municipal = recursos.getString(R.string.seletor_sec_municipal),
    intermunicipal = recursos.getString(R.string.seletor_sec_intermunicipal),
    brtTodos = recursos.getString(R.string.seletor_brt_todos),
    brtTodosDescricao = recursos.getString(R.string.seletor_brt_todos_desc),
    brtLinha = { recursos.getString(R.string.busca_brt_linha, it) },
    brtLinhaDescricao = { recursos.getString(R.string.busca_brt_linha_sub, it) },
    linha = { recursos.getString(R.string.busca_linha, it) },
    acompanharCodigo = { recursos.getString(R.string.busca_acompanhar, it) },
    intermunicipalSub = { recursos.getString(R.string.busca_intermunicipal_sub, it) },
    operadoras = { recursos.getQuantityString(R.plurals.busca_operadoras, it, it) },
    variantes = { recursos.getQuantityString(R.plurals.busca_variantes, it, it) },
    semCatalogo = recursos.getString(R.string.seletor_sem_catalogo),
    foraDoCatalogo = recursos.getString(R.string.seletor_fora_catalogo)
)
