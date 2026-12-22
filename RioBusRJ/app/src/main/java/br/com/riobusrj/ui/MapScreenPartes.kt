package br.com.riobusrj.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.riobusrj.R
import br.com.riobusrj.alerta.AlertaChegadaService
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.update.AtualizacaoViewModel
import br.com.riobusrj.util.CoresLinha
import kotlinx.coroutines.launch

/** Guia por sentido; só recompõe quando paradas, horários ou alertas mudam. */
@Composable
internal fun GuiaConectado(vm: MainViewModel, onAvisarNaMinhaPosicao: (linhaId: String) -> Unit) {
    val guia by vm.guia.collectAsStateWithLifecycle()
    val id = guia.linhaGuiaId ?: return
    val context = LocalContext.current
    val modoAvisos = remember(id, guia.avisosSegundoPlano) {
        when {
            !guia.avisosSegundoPlano -> ModoAvisos.SO_APP_ABERTO
            AlertaChegadaService.podeNotificar(context) -> ModoAvisos.SEGUNDO_PLANO
            else -> ModoAvisos.SEM_PERMISSAO
        }
    }
    LinhaGuiaSheet(
        linha = guia.linhaGuiaRotulo ?: guia.linhaGuiaCodigo.orEmpty(),
        paradas = guia.paradas,
        frequencias = guia.frequencias,
        programacaoVencidaEm = guia.programacaoVencidaEm,
        alertas = remember(guia.alertas, id) { guia.alertas.filter { it.linhaId == id } },
        carregando = guia.carregando,
        onAlternarAlerta = vm::alternarAlertaParada,
        onFechar = vm::fecharGuiaLinha,
        modoAvisos = modoAvisos,
        detro = guia.detro,
        onAvisarNaMinhaPosicao = { onAvisarNaMinhaPosicao(id) },
        onRemoverAlerta = { vm.removerAlerta(it.id) }
    )
}

@Composable
internal fun CartaoInferiorConectado(
    vm: MainViewModel,
    mapa: MapaState,
    veiculoSelecionado: Veiculo?,
    semVeiculos: Boolean,
    escuro: Boolean,
    onAbrir: () -> Unit,
    onFecharVeiculo: () -> Unit,
    onFecharAviso: () -> Unit
) {
    val cabecalho by vm.cabecalho.collectAsStateWithLifecycle()
    AnimatedVisibility(
        visible = veiculoSelecionado != null || semVeiculos,
        enter = fadeIn(tween(DURACAO_FOLHA_MS)) +
            slideInVertically(tween(DURACAO_FOLHA_MS, easing = FastOutSlowInEasing)) { it / 3 },
        exit = fadeOut(tween(DURACAO_FOLHA_MS))
    ) {
        if (veiculoSelecionado != null) {
            CartaoVeiculo(
                veiculo = veiculoSelecionado,
                indice = indiceDaLinha(mapa.selecionadas, veiculoSelecionado),
                escuro = escuro,
                semConexao = cabecalho.semConexao,
                onAbrir = onAbrir,
                onFechar = onFecharVeiculo
            )
        } else {
            val linha = mapa.selecionadas.firstOrNull()
            val estadoVazio = estadoVazioMapa(mapa, cabecalho)
            CartaoSemVeiculos(
                rotuloLinha = linha?.rotulo ?: "—",
                descricao = descricaoSemVeiculos(mapa, cabecalho, estadoVazio),
                falhaConsulta = estadoVazio == EstadoVazioMapa.FALHA_CONSULTA,
                onFechar = onFecharAviso
            )
        }
    }
}

@Composable
internal fun DetalheVeiculoConectado(
    vm: MainViewModel,
    veiculo: Veiculo,
    indice: Int,
    escuro: Boolean,
    seguindo: Boolean,
    usuarioLat: Double?,
    usuarioLon: Double?,
    segmentosTracado: List<br.com.riobusrj.data.model.SegmentoTracado>,
    velocidadeMediaKmh: Double?,
    paradas: List<br.com.riobusrj.data.model.ParadaLinhaGtfs>,
    rumoGraus: Float?,
    onFechar: () -> Unit,
    onSeguir: () -> Unit,
    onCompartilhar: () -> Unit
) {
    val cabecalho by vm.cabecalho.collectAsStateWithLifecycle()
    LaunchedEffect(veiculo.fonte, veiculo.linhaCodigo) { vm.carregarParadasDaLinha(veiculo) }
    VeiculoDetalheSheet(
        veiculo = veiculo,
        indice = indice,
        escuro = escuro,
        seguindo = seguindo,
        sinalAtrasado = cabecalho.semConexao || isSinalAtrasado(veiculo),
        usuarioLat = usuarioLat,
        usuarioLon = usuarioLon,
        segmentosTracado = segmentosTracado,
        velocidadeMediaKmh = velocidadeMediaKmh,
        paradas = paradas,
        rumoGraus = rumoGraus,
        onFechar = onFechar,
        onSeguir = onSeguir,
        onCompartilhar = onCompartilhar
    )
}

@Composable
internal fun SeletorConectado(
    vm: MainViewModel,
    mostrarPerto: Boolean,
    onFechar: () -> Unit
) {
    val state by vm.telasCheias.collectAsStateWithLifecycle()
    TelaSeletorLinhas(
        state = state,
        onAlternar = vm::alternarLinha,
        onFechar = onFechar,
        onAbrirGuia = { linha ->
            vm.abrirGuiaLinha(linha)
            onFechar()
        },
        mostrarPerto = mostrarPerto
    )
}

@Composable
internal fun ConfiguracoesConectado(
    vm: MainViewModel,
    atualizacaoVm: AtualizacaoViewModel,
    onFechar: () -> Unit
) {
    val state by vm.telasCheias.collectAsStateWithLifecycle()
    val atualizacaoState by atualizacaoVm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Só liga a opção se a notificação puder de fato aparecer (Android 13+ pede permissão).
    val pedirNotificacoes = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        vm.definirAvisosSegundoPlano(AlertaChegadaService.podeNotificar(context))
    }
    TelaConfiguracoes(
        state = state,
        atualizacao = atualizacaoState,
        acoes = AcoesConfiguracoes(
            onDefinirTema = vm::definirTema,
            onAlternarOcultarInativos = vm::alternarOcultarInativos,
            onAlternarAbrirNaLocalizacao = vm::alternarAbrirNaLocalizacao,
            onAlternarTracados = vm::alternarTracados,
            onAlternarTracadosTodasLinhas = vm::alternarTracadosTodasLinhas,
            onAlternarTransito = vm::alternarTransito,
            onAlternarProjecaoTracado = vm::alternarProjecaoTracado,
            onAlternarEconomizarDados = vm::alternarEconomizarDadosMoveis,
            onAlternarAtualizarAoSair = vm::alternarAtualizarAoSair,
            onAlternarCartaoProximo = vm::alternarCartaoProximo,
            onAlternarAvisos = {
                when {
                    state.avisosSegundoPlano -> vm.definirAvisosSegundoPlano(false)
                    AlertaChegadaService.podeNotificar(context) -> vm.definirAvisosSegundoPlano(true)
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                        pedirNotificacoes.launch(Manifest.permission.POST_NOTIFICATIONS)
                    // Abaixo do 13 não há o que pedir: as notificações do app estão desligadas no sistema.
                    else -> vm.definirAvisosSegundoPlano(false)
                }
            },
            onBaixarGtfs = { confirmado ->
                vm.baixarGtfs(confirmado)
                if (!confirmado) vm.carregarCatalogo(forcarRede = true)
            },
            onLimparAvisoGtfs = vm::limparAvisoGtfs,
            onVerificarAtualizacao = atualizacaoVm::verificarAgora,
            onBaixarAtualizacaoForcado = atualizacaoVm::prepararDownloadForcado,
            onConfirmarDownloadAtualizacao = atualizacaoVm::confirmarDownloadForcado,
            onCancelarDownloadAtualizacao = atualizacaoVm::cancelarConfirmacaoDownload,
            onInstalarAtualizacao = { atualizacaoVm.instalar() },
            onBaixarAtualizacaoNavegador = { abrirDownloadPeloNavegador(context, atualizacaoVm) }
        ),
        onFechar = onFechar
    )
}

/** Faixa "só esta linha" (3a/3b) enquanto um chip filtra o mapa. */
@Composable
internal fun FaixaFiltroConectada(vm: MainViewModel, mapa: MapaState, escuro: Boolean, visivel: Boolean) {
    val cabecalho by vm.cabecalho.collectAsStateWithLifecycle()
    val indice = mapa.selecionadas.indexOfFirst { it.chaveId == mapa.filtroLinhaId }
    val linha = mapa.selecionadas.getOrNull(indice)
    AnimatedVisibility(
        visible = visivel && linha != null,
        enter = fadeIn(tween(DURACAO_FAIXA_MS)),
        exit = fadeOut(tween(DURACAO_FAIXA_MS))
    ) {
        val atual = linha ?: return@AnimatedVisibility
        val nome = when (atual) {
            is LinhaSelecionada.Sppo -> cabecalho.rotasGtfs[atual.codigo.uppercase()]
            is LinhaSelecionada.Detro -> atual.nome.takeIf { it.isNotBlank() }?.let(::nomeLegivel)
            is LinhaSelecionada.Brt -> null
        }
        FaixaFiltro(
            rotulo = rotuloChip(atual),
            nome = nome,
            noAr = mapa.veiculos.size,
            cor = Color(CoresLinha.argbDaSelecao(atual, indice, escuro)),
            onVerTodas = { vm.definirFiltroLinha(null) }
        )
    }
}

/** Mesmo motivo do [ConteudoDoMapa]: o cabeçalho coleta só o recorte dele. */
@Composable
internal fun CabecalhoConectado(
    vm: MainViewModel,
    onRemover: (LinhaSelecionada) -> Unit,
    onFiltro: (LinhaSelecionada?) -> Unit,
    onOpcoes: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cabecalho by vm.cabecalho.collectAsStateWithLifecycle()
    MapHeader(
        state = cabecalho,
        onRemover = onRemover,
        onFiltro = onFiltro,
        onOpcoes = onOpcoes,
        modifier = modifier
    )
}

@Composable
private fun descricaoSemVeiculos(
    mapa: MapaState,
    cabecalho: CabecalhoState,
    estado: EstadoVazioMapa
): String {
    if (estado == EstadoVazioMapa.FALHA_CONSULTA) {
        return stringResource(R.string.mapa_consulta_falhou_desc)
    }
    val linha = mapa.selecionadas.firstOrNull()
    val nome = when (linha) {
        is LinhaSelecionada.Sppo -> cabecalho.rotasGtfs[linha.codigo.uppercase()]
        is LinhaSelecionada.Detro -> linha.nome
        else -> null
    } ?: stringResource(R.string.mapa_sem_veiculos_padrao)
    return cabecalho.ultimaAtualizacaoMs
        ?.let { stringResource(R.string.mapa_ultimo_as, nome, horaCurtaDoDia(it)) }
        ?: nome
}
