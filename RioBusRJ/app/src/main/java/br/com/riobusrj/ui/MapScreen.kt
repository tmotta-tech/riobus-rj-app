package br.com.riobusrj.ui

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import br.com.riobusrj.R
import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.ui.theme.LocalRioBusTokens
import br.com.riobusrj.update.AtualizacaoEstado
import br.com.riobusrj.update.AtualizacaoViewModel
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Transições do handoff: folhas em 220 ms, trocas de faixa em 180 ms. */
internal const val DURACAO_FOLHA_MS = 220

internal const val DURACAO_FAIXA_MS = 180

/** Telas cheias abertas sobre o mapa (rodada 4). */
private enum class TelaAberta { SELETOR, CONFIGURACOES }

@Composable
fun MapScreen(
    vm: MainViewModel,
    escuro: Boolean,
    atualizacaoPendente: Int? = null,
    onAtualizacaoPendenteTratada: () -> Unit = {}
) {
    val mapa by vm.mapa.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val atualizacaoVm: AtualizacaoViewModel = viewModel(factory = AtualizacaoViewModel.Factory)
    val atualizacao by atualizacaoVm.state.collectAsStateWithLifecycle()
    val tokens = LocalRioBusTokens.current
    val escopo = rememberCoroutineScope()
    val densidade = LocalDensity.current

    var telaAberta by rememberSaveable { mutableStateOf<TelaAberta?>(null) }
    var selecionadoChave by rememberSaveable { mutableStateOf<String?>(null) }
    var mostrarDetalhe by rememberSaveable { mutableStateOf(false) }
    var avisoSemVeiculosVisivel by rememberSaveable { mutableStateOf(true) }
    var alturaHeaderPx by remember { mutableIntStateOf(0) }
    var alturaCartoesPx by remember { mutableIntStateOf(0) }

    val estadoCamera = rememberEstadoCamera(mapa.veiculos)
    val camera = estadoCamera.posicao
    val local = rememberEstadoLocalizacao(camera)
    val animacoesAtivas = rememberAnimacoesAtivas(context)
    val estiloClaro = remember { MapStyleOptions.loadRawResourceStyle(context, R.raw.map_style_clean) }
    val estiloEscuro = remember { MapStyleOptions.loadRawResourceStyle(context, R.raw.map_style_dark) }
    val snackbar = remember { SnackbarHostState() }
    val avisoAtualizacaoIndisponivel = stringResource(R.string.atualizacao_notif_indisponivel)

    AbrirNaLocalizacao(vm, estadoCamera, local)

    LaunchedEffect(atualizacao.mensagemAcao) {
        val mensagem = atualizacao.mensagemAcao ?: return@LaunchedEffect
        atualizacaoVm.mensagemAcaoMostrada()
        // Com uma tela cheia aberta a Snackbar do mapa fica escondida atrás dela.
        if (telaAberta != null) {
            Toast.makeText(context, mensagem, Toast.LENGTH_LONG).show()
        } else {
            escopo.launch { snackbar.showSnackbar(mensagem) }
        }
    }

    LaunchedEffect(atualizacaoPendente, atualizacao.habilitado, atualizacao.estado) {
        val versionCode = atualizacaoPendente ?: return@LaunchedEffect
        if (!atualizacao.habilitado) return@LaunchedEffect
        onAtualizacaoPendenteTratada()
        if ((atualizacao.estado as? AtualizacaoEstado.Pronta)?.versionCode == versionCode) {
            atualizacaoVm.instalar()
        } else {
            escopo.launch {
                snackbar.showSnackbar(avisoAtualizacaoIndisponivel)
            }
        }
    }

    ObservarCicloDePolling(vm)

    // Uma seleção nova volta a permitir o aviso de "nenhum ônibus no ar".
    LaunchedEffect(mapa.selecionadas) { avisoSemVeiculosVisivel = true }
    AvisosEmSnackbar(
        vm = vm,
        snackbar = snackbar,
        onAtualizacaoObrigatoria = atualizacaoVm::verificarAgora,
        onAbrirConfiguracoes = { telaAberta = TelaAberta.CONFIGURACOES }
    )
    DicaMarcarLugar(vm = vm, mapa = mapa, snackbar = snackbar)
    NovidadesDaVersao(vm)

    val alturaHeader = if (alturaHeaderPx > 0) {
        with(densidade) { alturaHeaderPx.toDp() }
    } else {
        110.dp
    }
    val alturaCartoes = with(densidade) { alturaCartoesPx.toDp() }

    val veiculoSelecionado = selecionadoChave?.let(mapa.veiculos::get)
    val temLocal = local.latitude != null && local.longitude != null
    LaunchedEffect(mapa.selecionadas, temLocal) { if (temLocal) vm.carregarParadasDasSelecionadas() }
    // Projeta cada ônibus no percurso da linha: fora da thread principal,
    // senão cada rodada de polling custava quadros no mapa.
    val proximo by produceState<ProximoOnibus?>(
        initialValue = null,
        mapa.veiculos, mapa.paradasChegada, mapa.velocidadesMedias, mapa.rumosDerivados,
        mapa.tracadosDetro, mapa.tracadosAlertasDetro, mapa.locaisMarcados, mapa.selecionadas,
        mapa.cartaoProximoAtivo, local.latitude, local.longitude
    ) {
        val lat = local.latitude
        val lon = local.longitude
        value = if (lat == null || lon == null || !mapa.cartaoProximoAtivo) {
            null
        } else {
            val retrato = mapa
            withContext(Dispatchers.Default) {
                proximoOnibus(
                    retrato.veiculos.values, br.com.riobusrj.data.model.PontoGeografico(lat, lon),
                    retrato.paradasChegada, retrato.velocidadesMedias, retrato.rumosDerivados,
                    System.currentTimeMillis(),
                    tracadosDetro = retrato.tracadosDetro + retrato.tracadosAlertasDetro,
                    locaisMarcados = retrato.locaisMarcados.associateBy { it.linhaId },
                    chaveDaLinhaDetro = { chaveDaLinha(it, retrato.selecionadas) }
                )
            }
        }
    }
    val primeiroUso = mapa.selecionadas.isEmpty()
    val cabecalho by vm.cabecalho.collectAsStateWithLifecycle()
    val semVeiculos = !primeiroUso && mapa.veiculos.isEmpty() &&
        !cabecalho.atualizando && cabecalho.ultimaAtualizacaoMs != null && avisoSemVeiculosVisivel
    // Toque longo no mapa com linha DETRO acompanhada: marcar o lugar de embarque.
    var localParaMarcar by remember { mutableStateOf<LatLng?>(null) }
    var localParaRemover by remember { mutableStateOf<AlertaParada?>(null) }
    val recursos = LocalResources.current
    val avisoCriado = { linhaId: String ->
        val codigo = mapa.selecionadas.firstOrNull { it.chaveId == linhaId }?.rotulo.orEmpty()
        Toast.makeText(context, recursos.getString(R.string.marcar_feito, codigo), Toast.LENGTH_SHORT).show()
    }
    val abrirSeletor = {
        local.latitude?.let { lat -> local.longitude?.let { lon -> vm.buscarLinhasPerto(lat, lon) } }
        telaAberta = TelaAberta.SELETOR
    }

    // Zoom e giro lidos por derivação: a camada de marcadores só recompõe
    // quando o tamanho da gota muda ou o mapa gira, não a cada quadro do gesto.
    val zoomProximo by remember { derivedStateOf { camera.position.zoom >= ZOOM_GOTA_CHEIA } }
    val rumoCamera by remember { derivedStateOf { camera.position.bearing.roundToInt().toFloat() } }

    Box(Modifier.fillMaxSize().background(tokens.surfaceMap)) {
        GoogleMap(
            modifier = Modifier.fillMaxSize(),
            cameraPositionState = camera,
            properties = MapProperties(
                mapStyleOptions = if (escuro) estiloEscuro else estiloClaro,
                isMyLocationEnabled = local.temPermissao,
                isTrafficEnabled = mapa.transitoAtivo
            ),
            uiSettings = MapUiSettings(
                zoomControlsEnabled = false,
                myLocationButtonEnabled = false,
                mapToolbarEnabled = false
            ),
            onMapClick = {
                selecionadoChave = null
                mostrarDetalhe = false
                estadoCamera.seguindoChave = null
            },
            onMapLongClick = { ponto ->
                if (vm.linhasDetroSelecionadas().isNotEmpty()) localParaMarcar = ponto
            },
            // Logo do Google acima da barra (20 + 52 + 12) e de qualquer cartão visível.
            contentPadding = PaddingValues(top = alturaHeader + 8.dp, bottom = 84.dp + alturaCartoes)
        ) {
            ConteudoDoMapa(
                vm = vm,
                animacoesAtivas = animacoesAtivas,
                escuro = escuro,
                selecionadoChave = selecionadoChave,
                zoomProximo = zoomProximo,
                rumoCamera = rumoCamera,
                onMarkerClick = { selecionadoChave = it; mostrarDetalhe = false },
                onLocalMarcadoClick = { localParaRemover = it }
            )
        }

        if (primeiroUso) VeuMapa()

        CabecalhoConectado(
            vm = vm,
            onRemover = vm::alternarLinha,
            onFiltro = vm::definirFiltroLinha,
            onOpcoes = { telaAberta = TelaAberta.CONFIGURACOES },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .onGloballyPositioned { alturaHeaderPx = it.size.height }
                .statusBarsPadding()
                .padding(horizontal = MargemMapa, vertical = 10.dp)
        )

        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = alturaHeader + 8.dp, start = MargemMapa, end = MargemMapa)
        ) {
            FaixaSemConexaoConectada(vm)
            // Some enquanto uma tela cheia está aberta: lá a atualização já
            // aparece nas configurações, e o aviso ficaria escondido atrás.
            if (telaAberta == null) {
                AvisoAtualizacaoConectado(
                    atualizacaoVm = atualizacaoVm,
                    onAbrirConfiguracoes = { telaAberta = TelaAberta.CONFIGURACOES }
                )
            }
        }

        PermissaoInstalacao(atualizacaoVm)

        if (primeiroUso) {
            CartaoPrimeiroUso(
                temPermissaoLocal = local.temPermissao,
                // O cartão de primeiro uso JÁ explica para que serve a
                // localização, então "Ativar" vai direto ao pedido do sistema.
                // O convite separado existe só para quem toca em `my_location`
                // sem ter concedido a permissão — aí a explicação ainda falta.
                onAtivarLocal = {
                    local.solicitar()
                },
                corDestaque = corDeDestaquePadrao(),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 96.dp)
            )
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 84.dp, start = MargemMapa, end = MargemMapa)
                .onGloballyPositioned { alturaCartoesPx = it.size.height }
        ) {
            val cartao = cartaoInferior(
                veiculoAberto = veiculoSelecionado != null,
                semVeiculos = semVeiculos,
                proximo = proximo != null && mapa.cartaoProximoAtivo,
                filtro = mapa.selecionadas.any { it.chaveId == mapa.filtroLinhaId }
            )
            FaixaFiltroConectada(vm = vm, mapa = mapa, escuro = escuro, visivel = cartao == CartaoInferior.FILTRO)
            AnimatedVisibility(
                visible = cartao == CartaoInferior.PROXIMO,
                enter = fadeIn(tween(DURACAO_FOLHA_MS)),
                exit = fadeOut(tween(DURACAO_FOLHA_MS))
            ) {
                proximo?.let { alvo ->
                    CartaoProximoOnibus(
                        proximo = alvo,
                        indice = indiceDaLinha(mapa.selecionadas, alvo.veiculo),
                        escuro = escuro,
                        onClick = {
                            selecionadoChave = alvo.veiculo.chave
                            estadoCamera.seguindoChave = alvo.veiculo.chave
                        }
                    )
                }
            }
            CartaoInferiorConectado(
                vm = vm,
                mapa = mapa,
                veiculoSelecionado = veiculoSelecionado,
                semVeiculos = cartao == CartaoInferior.SEM_VEICULOS,
                escuro = escuro,
                onAbrir = { mostrarDetalhe = true },
                onFecharVeiculo = { selecionadoChave = null; estadoCamera.seguindoChave = null },
                onFecharAviso = { avisoSemVeiculosVisivel = false }
            )
        }

        if (local.convite) {
            ConviteLocalizacao(
                onAtivar = {
                    local.convite = false
                    local.solicitar()
                },
                onFechar = { local.convite = false },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 92.dp, start = 16.dp, end = 16.dp)
            )
        }

        BarraInferior(
            quantidadeLinhas = mapa.selecionadas.size,
            onLocalizacao = {
                local.temPermissao = temPermissaoLocalizacao(context)
                if (local.temPermissao) {
                    posicaoDoUsuario(context) { lat, lon ->
                        local.latitude = lat; local.longitude = lon
                        escopo.launch {
                            camera.animate(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), 15f))
                        }
                    }
                } else {
                    local.convite = true
                }
            },
            onEscolher = abrirSeletor,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = MargemMapa, vertical = 20.dp)
        )

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 86.dp)
        )

        GuiaConectado(vm) { linhaId ->
            val lat = local.latitude
            val lon = local.longitude
            if (lat != null && lon != null) {
                vm.marcarLocalDetro(linhaId, lat, lon)
                avisoCriado(linhaId)
            } else {
                Toast.makeText(context, R.string.marcar_sem_local, Toast.LENGTH_SHORT).show()
                local.convite = true
            }
        }

        localParaRemover?.let { alerta ->
            DialogoRemoverLocalDetro(
                nome = alerta.paradaNome.ifBlank { stringResource(R.string.local_marcado) },
                linha = alerta.linhaCodigo,
                onRemover = { vm.removerAlerta(alerta.id); localParaRemover = null },
                onCancelar = { localParaRemover = null }
            )
        }

        localParaMarcar?.let { ponto ->
            DialogoMarcarLocalDetro(
                linhas = vm.linhasDetroSelecionadas(),
                onConfirmar = { linhaId ->
                    vm.marcarLocalDetro(linhaId, ponto.latitude, ponto.longitude)
                    avisoCriado(linhaId)
                    localParaMarcar = null
                },
                onCancelar = { localParaMarcar = null }
            )
        }

        if (mostrarDetalhe && veiculoSelecionado != null) {
            DetalheVeiculoConectado(
                vm = vm,
                veiculo = veiculoSelecionado,
                indice = indiceDaLinha(mapa.selecionadas, veiculoSelecionado),
                escuro = escuro,
                seguindo = estadoCamera.seguindoChave == veiculoSelecionado.chave,
                usuarioLat = local.latitude,
                usuarioLon = local.longitude,
                segmentosTracado = mapa.tracadosDetro[
                    chaveDaLinha(veiculoSelecionado, mapa.selecionadas)
                ].orEmpty(),
                velocidadeMediaKmh = mapa.velocidadesMedias[veiculoSelecionado.chave],
                paradas = mapa.paradasChegada[chaveParadasDaLinha(veiculoSelecionado)].orEmpty(),
                rumoGraus = veiculoSelecionado.direcaoGraus ?: mapa.rumosDerivados[veiculoSelecionado.chave],
                onFechar = { mostrarDetalhe = false },
                onSeguir = {
                    estadoCamera.seguindoChave =
                        if (estadoCamera.seguindoChave == veiculoSelecionado.chave) null else veiculoSelecionado.chave
                    mostrarDetalhe = false
                },
                onCompartilhar = { compartilharVeiculo(context, veiculoSelecionado) }
            )
        }

        AnimatedVisibility(
            visible = telaAberta != null,
            enter = fadeIn(tween(DURACAO_FOLHA_MS)) +
                slideInVertically(tween(DURACAO_FOLHA_MS, easing = FastOutSlowInEasing)) { it / 12 },
            exit = fadeOut(tween(DURACAO_FAIXA_MS))
        ) {
            // A última tela vista continua desenhada durante a saída.
            var ultima by remember { mutableStateOf(TelaAberta.SELETOR) }
            telaAberta?.let { ultima = it }
            when (ultima) {
                TelaAberta.SELETOR -> SeletorConectado(
                    vm = vm,
                    mostrarPerto = local.temPermissao,
                    onFechar = { telaAberta = null }
                )
                TelaAberta.CONFIGURACOES -> ConfiguracoesConectado(
                    vm = vm,
                    atualizacaoVm = atualizacaoVm,
                    onFechar = { telaAberta = null }
                )
            }
        }
    }
}
