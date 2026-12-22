package br.com.riobusrj.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DepartureBoard
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.Update
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Traffic
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import br.com.riobusrj.BuildConfig
import br.com.riobusrj.R
import br.com.riobusrj.ui.theme.LocalRioBusEscuro
import br.com.riobusrj.ui.theme.LocalRioBusTokens
import br.com.riobusrj.ui.theme.RioBusType
import br.com.riobusrj.update.AtualizacaoEstado
import br.com.riobusrj.update.AtualizacaoUiState
import br.com.riobusrj.util.CoresLinha
import br.com.riobusrj.util.CrashReporter
import br.com.riobusrj.data.source.DetroNormalizador
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Ações da tela de configurações; agrupadas para a assinatura não crescer a cada opção. */
internal data class AcoesConfiguracoes(
    val onDefinirTema: (String) -> Unit = {},
    val onAlternarOcultarInativos: () -> Unit = {},
    val onAlternarAbrirNaLocalizacao: () -> Unit = {},
    val onAlternarTracados: () -> Unit = {},
    val onAlternarTracadosTodasLinhas: () -> Unit = {},
    val onAlternarTransito: () -> Unit = {},
    val onAlternarProjecaoTracado: () -> Unit = {},
    val onAlternarEconomizarDados: () -> Unit = {},
    val onAlternarAtualizarAoSair: () -> Unit = {},
    val onAlternarAvisos: () -> Unit = {},
    val onAlternarCartaoProximo: () -> Unit = {},
    val onBaixarGtfs: (confirmado: Boolean) -> Unit = {},
    val onLimparAvisoGtfs: () -> Unit = {},
    val onVerificarAtualizacao: () -> Unit = {},
    val onBaixarAtualizacaoForcado: () -> Unit = {},
    val onConfirmarDownloadAtualizacao: () -> Unit = {},
    val onCancelarDownloadAtualizacao: () -> Unit = {},
    val onInstalarAtualizacao: () -> Unit = {},
    val onBaixarAtualizacaoNavegador: () -> Unit = {}
)

/**
 * Configurações em tela própria (rodada 4, 12a/12b), aberta pelo `tune` do
 * cabeçalho. Grupos na ordem de uso: Mapa, Atualização ao vivo, Notificações,
 * Dados e app, Sobre. A nova versão do app aparece aqui com "Instalar", em vez
 * de um aviso por cima do mapa.
 */
@Composable
internal fun TelaConfiguracoes(
    state: UiState,
    atualizacao: AtualizacaoUiState,
    acoes: AcoesConfiguracoes,
    onFechar: () -> Unit
) {
    BackHandler(onBack = onFechar)
    val tokens = LocalRioBusTokens.current
    val rolagem = rememberScrollState()
    var mostrarLicencas by remember { mutableStateOf(false) }
    var mostrarFontes by remember { mutableStateOf(false) }

    DialogosConfiguracoes(
        state = state,
        atualizacao = atualizacao,
        acoes = acoes,
        mostrarLicencas = mostrarLicencas,
        onFecharLicencas = { mostrarLicencas = false },
        mostrarFontes = mostrarFontes,
        onFecharFontes = { mostrarFontes = false }
    )

    Surface(color = tokens.tela, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            val rolou by remember { derivedStateOf { rolagem.value > 0 } }
            BarraTopoTela(
                titulo = stringResource(R.string.config_titulo),
                onVoltar = onFechar,
                modifier = Modifier
                    .background(tokens.tela)
                    .drawBehind {
                        if (rolou) drawLine(tokens.border, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                    }
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(22.dp),
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rolagem)
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp)
            ) {
                SecaoMapa(state, acoes)
                SecaoAoVivo(state, acoes)
                SecaoNotificacoes(state.avisosSegundoPlano, acoes.onAlternarAvisos)
                SecaoDados(state, atualizacao, acoes)
                SecaoSobre(onFontes = { mostrarFontes = true }, onLicencas = { mostrarLicencas = true })
            }
        }
    }
}

@Composable
private fun Secao(titulo: String, conteudo: @Composable () -> Unit) {
    Column {
        RotuloSecao(titulo)
        conteudo()
    }
}

/** Linha de 64 dp: ícone 22 · título + subtítulo · controle à direita. */
@Composable
private fun LinhaConfig(
    icone: ImageVector,
    titulo: String,
    subtitulo: String?,
    modifier: Modifier = Modifier,
    corIcone: Color = LocalRioBusTokens.current.textSecondary,
    subtituloMono: Boolean = false,
    alturaMinima: Dp = 64.dp,
    trailing: @Composable () -> Unit = {}
) {
    val tokens = LocalRioBusTokens.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = alturaMinima)
            .padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp)
    ) {
        Icon(icone, null, tint = corIcone, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(titulo, style = RioBusType.tituloConfig, color = tokens.ink)
            if (subtitulo != null) {
                Text(
                    subtitulo,
                    style = if (subtituloMono) RioBusType.subConfigMono else RioBusType.subConfig,
                    color = tokens.textSecondary
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        trailing()
    }
}

@Composable
private fun LinhaChave(
    icone: ImageVector,
    titulo: String,
    subtitulo: String,
    ligado: Boolean,
    onAlternar: () -> Unit
) {
    LinhaConfig(icone = icone, titulo = titulo, subtitulo = subtitulo) {
        ChaveRioBus(ligado = ligado, onAlternar = onAlternar, descricao = titulo)
    }
}

// ---- Mapa ----

@Composable
private fun SecaoMapa(state: UiState, acoes: AcoesConfiguracoes) {
    Secao(stringResource(R.string.config_secao_mapa)) {
        CartaoGrupo(Modifier.clip(RaioGrupo)) {
            SeletorTema(tema = state.tema, onDefinir = acoes.onDefinirTema)
            SeparadorGrupo()
            LinhaChave(
                Icons.Default.VisibilityOff,
                stringResource(R.string.acao_ocultar_inativos),
                stringResource(R.string.opcoes_ocultar_parados_sub),
                state.ocultarInativos,
                acoes.onAlternarOcultarInativos
            )
            SeparadorGrupo()
            LinhaChave(
                Icons.Default.MyLocation,
                stringResource(R.string.config_abrir_localizacao),
                stringResource(R.string.config_abrir_localizacao_sub),
                state.abrirNaLocalizacao,
                acoes.onAlternarAbrirNaLocalizacao
            )
            SeparadorGrupo()
            LinhaChave(
                Icons.Default.DepartureBoard,
                stringResource(R.string.opcoes_cartao_proximo),
                stringResource(R.string.opcoes_cartao_proximo_sub),
                state.cartaoProximoAtivo,
                acoes.onAlternarCartaoProximo
            )
            SeparadorGrupo()
            LinhaChave(
                Icons.Default.Route,
                stringResource(R.string.opcoes_tracados),
                stringResource(R.string.opcoes_tracados_sub),
                state.tracadosAtivos,
                acoes.onAlternarTracados
            )
            if (state.tracadosAtivos) {
                SeparadorGrupo()
                LinhaChave(
                    Icons.Default.Route,
                    stringResource(R.string.opcoes_tracados_todas),
                    stringResource(R.string.opcoes_tracados_todas_sub),
                    state.tracadosTodasLinhas,
                    acoes.onAlternarTracadosTodasLinhas
                )
                SeparadorGrupo()
                LinhaChave(
                    Icons.Default.DirectionsBus,
                    stringResource(R.string.opcoes_projecao_tracado),
                    stringResource(
                        if (state.projecaoTracadoRemota) R.string.opcoes_projecao_tracado_sub
                        else R.string.opcoes_projecao_tracado_desligada
                    ),
                    state.projecaoTracado,
                    acoes.onAlternarProjecaoTracado
                )
            }
            SeparadorGrupo()
            LinhaChave(
                Icons.Default.Traffic,
                stringResource(R.string.opcoes_transito),
                stringResource(R.string.opcoes_transito_sub),
                state.transitoAtivo,
                acoes.onAlternarTransito
            )
        }
    }
}

/** Tema escolhido vendo o mapa: Sistema (metade/metade), Claro, Escuro. */
@Composable
private fun SeletorTema(tema: String, onDefinir: (String) -> Unit) {
    val tokens = LocalRioBusTokens.current
    val opcoes = listOf(
        "auto" to stringResource(R.string.config_tema_sistema),
        "claro" to stringResource(R.string.config_tema_claro),
        "escuro" to stringResource(R.string.config_tema_escuro)
    )
    Column(Modifier.padding(14.dp)) {
        Text(stringResource(R.string.opcoes_tema), style = RioBusType.tituloConfig, color = tokens.ink)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.selectableGroup()) {
            opcoes.forEach { (valor, rotulo) ->
                val ativo = tema == valor
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .selectable(selected = ativo, role = Role.RadioButton, onClick = { onDefinir(valor) })
                ) {
                    MiniaturaMapa(valor = valor, ativo = ativo)
                    Spacer(Modifier.height(7.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 24.dp)) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(16.dp).border(2.dp, if (ativo) tokens.ink else tokens.textSecondary, CircleShape)
                        ) {
                            if (ativo) Box(Modifier.size(8.dp).background(tokens.ink, CircleShape))
                        }
                        Spacer(Modifier.width(5.dp))
                        Text(rotulo, style = RioBusType.pilula, color = tokens.ink, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** Miniatura de 64 dp: fundo e vias do estilo do mapa, com duas gotas. */
@Composable
private fun MiniaturaMapa(valor: String, ativo: Boolean) {
    val tokens = LocalRioBusTokens.current
    val claro = Color(0xFFF4F1EB)
    val escuro = Color(0xFF242F3E)
    val forma = RoundedCornerShape(12.dp)
    val laranja = Color(CoresLinha.argb(CoresLinha.hueDoIndice(0), escuro = true))
    val ciano = Color(CoresLinha.argb(CoresLinha.hueDoIndice(4), escuro = true))
    Box(
        Modifier
            .fillMaxWidth()
            .height(64.dp)
            .then(if (ativo) Modifier.border(2.5.dp, tokens.ink, forma) else Modifier)
            .padding(if (ativo) 2.5.dp else 0.dp)
            .clip(forma)
            .drawBehind {
                fun grade(fundo: Color, via: Color, x0: Float, x1: Float) {
                    drawRect(fundo, topLeft = Offset(x0, 0f), size = androidx.compose.ui.geometry.Size(x1 - x0, size.height))
                    val passoX = 24.dp.toPx()
                    val passoY = 20.dp.toPx()
                    val traco = 2.dp.toPx()
                    var x = x0 + passoX - traco
                    while (x < x1) {
                        drawRect(via, Offset(x, 0f), androidx.compose.ui.geometry.Size(traco, size.height)); x += passoX
                    }
                    var y = passoY - traco
                    while (y < size.height) {
                        drawRect(via, Offset(x0, y), androidx.compose.ui.geometry.Size(x1 - x0, traco)); y += passoY
                    }
                }
                val viaClara = Color.White
                val viaEscura = Color(0xFF2C3747)
                when (valor) {
                    "claro" -> grade(claro, viaClara, 0f, size.width)
                    "escuro" -> grade(escuro, viaEscura, 0f, size.width)
                    else -> {
                        grade(claro, viaClara, 0f, size.width / 2f)
                        grade(escuro, viaEscura, size.width / 2f, size.width)
                    }
                }
            }
            .then(if (ativo) Modifier else Modifier.border(BordaCartao, tokens.border, forma))
    ) {
        Gota(laranja, lado = 14.dp, rumoGraus = 45f, miolo = 4.dp, modifier = Modifier.padding(start = 30.dp, top = 26.dp))
        Gota(ciano, lado = 14.dp, rumoGraus = -75f, miolo = 4.dp, modifier = Modifier.align(Alignment.TopEnd).padding(end = 22.dp, top = 14.dp))
    }
}

// ---- Atualização ao vivo ----

/** As posições vêm a cada 15 s; em dados móveis, dá para espaçar para 30 s. */
@Composable
private fun SecaoAoVivo(state: UiState, acoes: AcoesConfiguracoes) {
    Secao(stringResource(R.string.config_secao_ao_vivo)) {
        CartaoGrupo {
            LinhaChave(
                Icons.Default.SignalCellularAlt,
                stringResource(R.string.config_economizar_dados),
                stringResource(R.string.config_economizar_dados_sub),
                state.economizarDadosMoveis,
                acoes.onAlternarEconomizarDados
            )
            SeparadorGrupo()
            LinhaChave(
                Icons.Default.Update,
                stringResource(R.string.config_atualizar_ao_sair),
                stringResource(R.string.config_atualizar_ao_sair_sub),
                state.atualizarAoSair,
                acoes.onAlternarAtualizarAoSair
            )
        }
    }
}

// ---- Notificações ----

@Composable
private fun SecaoNotificacoes(ligado: Boolean, onAlternar: () -> Unit) {
    Secao(stringResource(R.string.config_secao_notificacoes)) {
        CartaoGrupo {
            LinhaChave(
                Icons.Default.NotificationsActive,
                stringResource(R.string.config_avisos),
                stringResource(R.string.config_avisos_sub),
                ligado,
                onAlternar
            )
        }
    }
}

// ---- Dados e app ----

@Composable
private fun SecaoDados(
    state: UiState,
    atualizacao: AtualizacaoUiState,
    acoes: AcoesConfiguracoes
) {
    val totalDetro = remember(state.catalogoDetro) { DetroNormalizador.agruparPorRota(state.catalogoDetro).size }
    val total = state.rotasGtfs.size + totalDetro
    Secao(stringResource(R.string.config_secao_dados)) {
        CartaoGrupo(Modifier.clip(RaioGrupo)) {
            val data = state.gtfsIdadeDias?.let { dias ->
                SimpleDateFormat("dd/MM", Locale.forLanguageTag("pt-BR"))
                    .format(Date(System.currentTimeMillis() - dias * 86_400_000L))
            }
            LinhaConfig(
                icone = Icons.AutoMirrored.Filled.FormatListBulleted,
                titulo = stringResource(R.string.opcoes_catalogo),
                subtitulo = pluralStringResource(R.plurals.config_catalogo_total, total, formatarMilhar(total)) +
                    (data?.let { " · $it" } ?: ""),
                subtituloMono = true,
                alturaMinima = 68.dp
            ) {
                BotaoContorno(
                    texto = stringResource(
                        if (state.baixandoGtfs) R.string.opcoes_catalogo_atualizando else R.string.acao_atualizar_curto
                    ),
                    habilitado = !state.baixandoGtfs,
                    onClick = { acoes.onBaixarGtfs(false) }
                )
            }
            if (atualizacao.habilitado) {
                SeparadorGrupo()
                LinhaAtualizacao(atualizacao, acoes)
            }
        }
    }
}

@Composable
private fun LinhaAtualizacao(atualizacao: AtualizacaoUiState, acoes: AcoesConfiguracoes) {
    val tokens = LocalRioBusTokens.current
    when (val estado = atualizacao.estado) {
        is AtualizacaoEstado.Pronta -> LinhaConfig(
            icone = Icons.Default.NewReleases,
            titulo = stringResource(R.string.config_versao_disponivel, estado.versionName),
            subtitulo = stringResource(
                R.string.config_versao_instalada, atualizacao.versionNameInstalada, formatarBytes(estado.tamanhoBytes)
            ),
            subtituloMono = true,
            corIcone = tokens.novidadeIcone,
            alturaMinima = 68.dp,
            modifier = Modifier.background(tokens.novidadeFundo)
        ) {
            BotaoCompacto(
                texto = stringResource(R.string.atualizacao_instalar),
                onClick = acoes.onInstalarAtualizacao,
                modifier = Modifier.height(40.dp)
            )
        }
        else -> Column {
            LinhaConfig(
                icone = Icons.Default.SystemUpdate,
                titulo = stringResource(R.string.atualizacao_opcoes_titulo),
                subtitulo = when (estado) {
                    is AtualizacaoEstado.AguardandoRede ->
                        stringResource(R.string.atualizacao_opcoes_status_aguardando)
                    is AtualizacaoEstado.Baixando ->
                        stringResource(R.string.atualizacao_opcoes_status_baixando, estado.progresso)
                    is AtualizacaoEstado.Erro ->
                        stringResource(R.string.atualizacao_opcoes_status_erro, estado.mensagemSanitizada)
                    else -> stringResource(R.string.atualizacao_opcoes_versao_instalada, atualizacao.versionNameInstalada)
                },
                alturaMinima = 68.dp
            ) {
                BotaoContorno(
                    texto = stringResource(
                        if (atualizacao.verificandoAgora) R.string.atualizacao_opcoes_verificando
                        else R.string.atualizacao_opcoes_verificar_curto
                    ),
                    habilitado = !atualizacao.verificandoAgora && estado !is AtualizacaoEstado.Baixando,
                    onClick = acoes.onVerificarAtualizacao
                )
            }
            if (estado !is AtualizacaoEstado.Baixando) {
                Text(
                    stringResource(R.string.atualizacao_opcoes_baixar_forcado),
                    style = RioBusType.subConfig,
                    color = tokens.textSecondary,
                    textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = acoes.onBaixarAtualizacaoForcado)
                        .heightIn(min = 48.dp)
                        .padding(start = 48.dp, end = 14.dp, top = 4.dp, bottom = 12.dp)
                )
                Text(
                    stringResource(R.string.atualizacao_opcoes_baixar_navegador),
                    style = RioBusType.subConfig,
                    color = tokens.textSecondary,
                    textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = acoes.onBaixarAtualizacaoNavegador)
                        .heightIn(min = 48.dp)
                        .padding(start = 48.dp, end = 14.dp, top = 4.dp, bottom = 12.dp)
                )
            }
        }
    }
}

/** Botão de 40 dp com contorno de 1,5 dp em `ink` ("Atualizar"). */
@Composable
private fun BotaoContorno(texto: String, onClick: () -> Unit, habilitado: Boolean = true) {
    val tokens = LocalRioBusTokens.current
    val forma = RoundedCornerShape(10.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(forma)
            .clickable(enabled = habilitado, role = Role.Button, onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .height(40.dp)
                .border(BordaCartao, if (habilitado) tokens.ink else tokens.textMuted, forma)
                .padding(horizontal = 14.dp)
        ) {
            Text(
                texto,
                style = RioBusType.botao.copy(fontSize = androidx.compose.ui.unit.TextUnit(13f, androidx.compose.ui.unit.TextUnitType.Sp)),
                color = if (habilitado) tokens.ink else tokens.textMuted,
                maxLines = 1
            )
        }
    }
}

// ---- Sobre ----

@Composable
private fun SecaoSobre(onFontes: () -> Unit, onLicencas: () -> Unit) {
    val tokens = LocalRioBusTokens.current
    val context = LocalContext.current
    val escopo = rememberCoroutineScope()
    val semRelatorio = stringResource(R.string.config_relatorio_nenhum)
    var mostrarPrecisao by remember { mutableStateOf(false) }
    if (mostrarPrecisao) PrecisaoPrevisaoDialog(onFechar = { mostrarPrecisao = false })
    Secao(stringResource(R.string.config_secao_sobre)) {
        CartaoGrupo(Modifier.clip(RaioGrupo)) {
            LinhaNavegacao(
                Icons.Default.BugReport,
                stringResource(R.string.config_relatorio),
                stringResource(R.string.config_relatorio_sub)
            ) {
                escopo.launch {
                    val relatorio = withContext(Dispatchers.IO) { CrashReporter.relatorioPendente(context) }
                    if (relatorio == null) {
                        Toast.makeText(context, semRelatorio, Toast.LENGTH_SHORT).show()
                    } else {
                        compartilharRelatorio(context, relatorio)
                    }
                }
            }
            SeparadorGrupo()
            LinhaNavegacao(
                Icons.Default.Timer,
                stringResource(R.string.precisao_titulo),
                stringResource(R.string.precisao_sub)
            ) { mostrarPrecisao = true }
            SeparadorGrupo()
            LinhaNavegacao(
                Icons.Default.Storage,
                stringResource(R.string.config_fontes),
                stringResource(R.string.config_fontes_sub),
                onFontes
            )
            SeparadorGrupo()
            LinhaNavegacao(
                Icons.Default.Description,
                stringResource(R.string.licencas_titulo),
                stringResource(R.string.licencas_subtitulo),
                onLicencas
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 14.dp)
        ) {
            Image(
                painterResource(R.drawable.ic_riobus_arte),
                contentDescription = null,
                modifier = Modifier.size(36.dp).clip(RoundedCornerShape(9.dp))
            )
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(R.string.config_rodape, BuildConfig.VERSION_NAME),
                style = RioBusType.subConfig.copy(fontSize = androidx.compose.ui.unit.TextUnit(11.5f, androidx.compose.ui.unit.TextUnitType.Sp)),
                color = tokens.textMuted
            )
        }
    }
}

@Composable
private fun LinhaNavegacao(icone: ImageVector, titulo: String, subtitulo: String, onClick: () -> Unit) {
    LinhaConfig(
        icone = icone,
        titulo = titulo,
        subtitulo = subtitulo,
        alturaMinima = 60.dp,
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) {}
    ) {
        Icon(Icons.Default.ChevronRight, null, tint = LocalRioBusTokens.current.textSecondary, modifier = Modifier.size(22.dp))
    }
}

/** "1 284": milhar com espaço fino, como no protótipo. */
internal fun formatarMilhar(n: Int): String =
    n.toString().reversed().chunked(3).joinToString(" ").reversed()

// ---- Diálogos ----

@Composable
private fun DialogosConfiguracoes(
    state: UiState,
    atualizacao: AtualizacaoUiState,
    acoes: AcoesConfiguracoes,
    mostrarLicencas: Boolean,
    onFecharLicencas: () -> Unit,
    mostrarFontes: Boolean,
    onFecharFontes: () -> Unit
) {
    if (state.confirmarGtfsRedeMedida) {
        AlertDialog(
            onDismissRequest = acoes.onLimparAvisoGtfs,
            title = { Text(stringResource(R.string.seletor_download_titulo)) },
            text = { Text(stringResource(R.string.seletor_download_mensagem)) },
            confirmButton = {
                TextButton(onClick = { acoes.onLimparAvisoGtfs(); acoes.onBaixarGtfs(true) }) {
                    Text(stringResource(R.string.seletor_baixar))
                }
            },
            dismissButton = {
                TextButton(onClick = acoes.onLimparAvisoGtfs) { Text(stringResource(R.string.seletor_agora_nao)) }
            }
        )
    }
    atualizacao.confirmacaoDownload?.let { confirmacao ->
        DialogoConfirmarDownloadForcado(
            tamanhoBytes = confirmacao.tamanhoBytes,
            onConfirmar = acoes.onConfirmarDownloadAtualizacao,
            onCancelar = acoes.onCancelarDownloadAtualizacao
        )
    }
    if (mostrarLicencas) LicencasDialog(onFechar = onFecharLicencas)
    if (mostrarFontes) {
        AlertDialog(
            onDismissRequest = onFecharFontes,
            title = { Text(stringResource(R.string.config_fontes)) },
            text = {
                Text(
                    stringResource(R.string.config_fontes_texto),
                    style = RioBusType.corpo,
                    modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())
                )
            },
            confirmButton = { TextButton(onClick = onFecharFontes) { Text(stringResource(R.string.licencas_fechar)) } }
        )
    }
}

@Composable
private fun LicencasDialog(onFechar: () -> Unit) {
    val contexto = LocalContext.current
    val mensagemIndisponivel = stringResource(R.string.licencas_indisponivel)
    val textoLicenca by produceState(initialValue = "", contexto, mensagemIndisponivel) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                contexto.assets.open("OFL.txt").bufferedReader().use { it.readText() }
            }.getOrElse { mensagemIndisponivel }
        }
    }
    AlertDialog(
        onDismissRequest = onFechar,
        title = { Text(stringResource(R.string.licencas_titulo)) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.licencas_fontes), style = RioBusType.tituloOpcao)
                Spacer(Modifier.height(12.dp))
                Text(textoLicenca.ifEmpty { stringResource(R.string.licencas_carregando) }, style = RioBusType.corpoPequeno)
            }
        },
        confirmButton = { TextButton(onClick = onFechar) { Text(stringResource(R.string.licencas_fechar)) } }
    )
}
