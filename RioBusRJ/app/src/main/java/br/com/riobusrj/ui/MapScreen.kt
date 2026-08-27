package br.com.riobusrj.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.riobusrj.R
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationOff
import br.com.riobusrj.ui.theme.LocalRioBusTokens
import br.com.riobusrj.ui.theme.RioBusType
import br.com.riobusrj.util.CoresLinha
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.maps.android.compose.CameraMoveStartedReason
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import kotlinx.coroutines.launch

private val CENTRO_RIO = LatLng(-22.9068, -43.1729)

/** Transições do handoff: folhas em 220 ms, trocas de faixa em 180 ms. */
private const val DURACAO_FOLHA_MS = 220
private const val DURACAO_FAIXA_MS = 180

@Composable
fun MapScreen(vm: MainViewModel, escuro: Boolean) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val tokens = LocalRioBusTokens.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val escopo = rememberCoroutineScope()
    val densidade = LocalDensity.current

    var seletorModo by remember { mutableStateOf<SeletorModo?>(null) }
    var selecionadoChave by rememberSaveable { mutableStateOf<String?>(null) }
    var mostrarDetalhe by rememberSaveable { mutableStateOf(false) }
    var avisoSemVeiculosVisivel by rememberSaveable { mutableStateOf(true) }
    var conviteLocalizacao by rememberSaveable { mutableStateOf(false) }
    var seguindoChave by rememberSaveable { mutableStateOf<String?>(null) }
    var alturaHeaderPx by remember { mutableIntStateOf(0) }
    var temPermissaoLocal by remember { mutableStateOf(temPermissaoLocalizacao(context)) }
    var usuarioLat by remember { mutableStateOf<Double?>(null) }
    var usuarioLon by remember { mutableStateOf<Double?>(null) }

    val camera = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(CENTRO_RIO, 11f)
    }
    val animacoesAtivas = remember(context) {
        Settings.Global.getFloat(
            context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        ) > 0f
    }
    val estiloClaro = remember { MapStyleOptions.loadRawResourceStyle(context, R.raw.map_style_clean) }
    val estiloEscuro = remember { MapStyleOptions.loadRawResourceStyle(context, R.raw.map_style_dark) }
    val snackbar = remember { SnackbarHostState() }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> vm.iniciarPolling()
                Lifecycle.Event.ON_STOP -> vm.pararPolling()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val pedirPermissao = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { concedidas ->
        temPermissaoLocal = concedidas.values.any { it }
        conviteLocalizacao = false
        if (temPermissaoLocal) {
            posicaoDoUsuario(context) { lat, lon ->
                usuarioLat = lat; usuarioLon = lon
                escopo.launch { camera.animate(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), 15f)) }
            }
        }
    }

    // "DE VOCÊ" e "CHEGA EM" precisam de uma posição; buscamos uma vez, sem
    // rastrear o usuário continuamente.
    LaunchedEffect(temPermissaoLocal) {
        if (temPermissaoLocal && usuarioLat == null) {
            posicaoDoUsuario(context) { lat, lon -> usuarioLat = lat; usuarioLon = lon }
        }
    }

    val veiculoSeguido = seguindoChave?.let(state.veiculos::get)
    LaunchedEffect(seguindoChave, veiculoSeguido?.latitude, veiculoSeguido?.longitude) {
        val v = veiculoSeguido ?: return@LaunchedEffect
        camera.animate(CameraUpdateFactory.newLatLng(LatLng(v.latitude, v.longitude)))
    }
    LaunchedEffect(camera.isMoving, camera.cameraMoveStartedReason) {
        if (camera.isMoving &&
            camera.cameraMoveStartedReason == CameraMoveStartedReason.GESTURE &&
            seguindoChave != null
        ) seguindoChave = null
    }

    // Uma seleção nova volta a permitir o aviso de "nenhum ônibus no ar".
    LaunchedEffect(state.selecionadas) { avisoSemVeiculosVisivel = true }
    LaunchedEffect(state.alertaChegadaMensagem) {
        val mensagem = state.alertaChegadaMensagem ?: return@LaunchedEffect
        snackbar.showSnackbar(mensagem.texto(context))
        vm.consumirAlertaChegada()
    }
    // O erro do estado nunca chegava a lugar nenhum: quem atingia o limite de
    // linhas nao recebia resposta alguma. Agora vai para a mesma Snackbar.
    LaunchedEffect(state.erro) {
        val mensagem = state.erro ?: return@LaunchedEffect
        snackbar.showSnackbar(mensagem.texto(context))
        vm.consumirErro()
    }

    val alturaHeader = if (alturaHeaderPx > 0) {
        with(densidade) { alturaHeaderPx.toDp() }
    } else {
        110.dp
    }

    val mapaState = if (state.filtroLinhaId == null) state else state.copy(
        veiculos = state.veiculos.filterValues { chaveDaLinha(it, state) == state.filtroLinhaId }
    )
    val veiculoSelecionado = selecionadoChave?.let(state.veiculos::get)
    val primeiroUso = state.selecionadas.isEmpty()

    Box(Modifier.fillMaxSize().background(tokens.surfaceMap)) {
        GoogleMap(
            modifier = Modifier.fillMaxSize(),
            cameraPositionState = camera,
            properties = MapProperties(
                mapStyleOptions = if (escuro) estiloEscuro else estiloClaro,
                isMyLocationEnabled = temPermissaoLocal
            ),
            uiSettings = MapUiSettings(
                zoomControlsEnabled = false,
                myLocationButtonEnabled = false,
                mapToolbarEnabled = false
            ),
            onMapClick = {
                selecionadoChave = null
                mostrarDetalhe = false
                seguindoChave = null
            },
            contentPadding = PaddingValues(top = alturaHeader + 8.dp, bottom = 110.dp)
        ) {
            if (state.tracado.size >= 2) {
                Polyline(
                    points = state.tracado.map { LatLng(it.first, it.second) },
                    color = Color(
                        CoresLinha.argbDaSelecao(
                            state.selecionadas.firstOrNull() ?: LinhaSelecionada.Sppo(""), 0, escuro
                        )
                    ).copy(alpha = .55f),
                    width = 7f
                )
            }
            MapMarkerLayer(
                state = mapaState,
                animacoesAtivas = animacoesAtivas,
                escuro = escuro,
                selecionadoChave = selecionadoChave,
                onMarkerClick = { selecionadoChave = it; mostrarDetalhe = false }
            )
        }

        if (primeiroUso) VeuMapa()

        // Anel do veículo selecionado: projetado do mapa para a tela, para
        // manter o tamanho em dp que o handoff especifica.
        if (veiculoSelecionado != null && animacoesAtivas) {
            AnelSelecao(
                centro = posicaoNaTela(camera, veiculoSelecionado),
                cor = Color(
                    corDoVeiculo(
                        veiculoSelecionado,
                        indiceDaLinha(state.selecionadas, veiculoSelecionado),
                        escuro
                    )
                ).copy(alpha = .18f)
            )
        }

        MapHeader(
            state = state,
            onRemover = vm::alternarLinha,
            onFiltro = vm::definirFiltroLinha,
            onOpcoes = { seletorModo = SeletorModo.OPCOES },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .onGloballyPositioned { alturaHeaderPx = it.size.height }
                .statusBarsPadding()
                .padding(horizontal = MargemMapa, vertical = 10.dp)
        )

        AnimatedVisibility(
            visible = state.semConexao,
            enter = fadeIn(tween(DURACAO_FAIXA_MS)),
            exit = fadeOut(tween(DURACAO_FAIXA_MS)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = alturaHeader + 8.dp, start = MargemMapa, end = MargemMapa)
        ) {
            FaixaSemConexao(
                ultimaAtualizacaoMs = state.ultimaAtualizacaoMs,
                proximaTentativaSegundos = null,
                onTentar = { vm.atualizarAgora() }
            )
        }

        if (primeiroUso) {
            CartaoPrimeiroUso(
                temPermissaoLocal = temPermissaoLocal,
                onEscolher = { seletorModo = SeletorModo.LINHAS },
                // O cartão de primeiro uso JÁ explica para que serve a
                // localização, então "Ativar" vai direto ao pedido do sistema.
                // O convite separado existe só para quem toca em `my_location`
                // sem ter concedido a permissão — aí a explicação ainda falta.
                onAtivarLocal = {
                    pedirPermissao.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        )
                    )
                },
                corDestaque = corDeDestaquePadrao(),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 96.dp)
            )
        }

        // Cartão inferior: veículo selecionado tem prioridade; senão, o aviso
        // de linha sem veículos no ar.
        val semVeiculos = !primeiroUso && state.veiculos.isEmpty() &&
            !state.atualizando && state.ultimaAtualizacaoMs != null && avisoSemVeiculosVisivel
        AnimatedVisibility(
            visible = veiculoSelecionado != null || semVeiculos,
            enter = fadeIn(tween(DURACAO_FOLHA_MS)) +
                slideInVertically(tween(DURACAO_FOLHA_MS, easing = FastOutSlowInEasing)) { it / 3 },
            exit = fadeOut(tween(DURACAO_FOLHA_MS)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 84.dp, start = MargemMapa, end = MargemMapa)
        ) {
            if (veiculoSelecionado != null) {
                CartaoVeiculo(
                    veiculo = veiculoSelecionado,
                    indice = indiceDaLinha(state.selecionadas, veiculoSelecionado),
                    escuro = escuro,
                    semConexao = state.semConexao,
                    onAbrir = { mostrarDetalhe = true },
                    onFechar = { selecionadoChave = null; seguindoChave = null }
                )
            } else {
                val linha = state.selecionadas.firstOrNull()
                CartaoSemVeiculos(
                    rotuloLinha = linha?.rotulo ?: "—",
                    descricao = descricaoSemVeiculos(state),
                    onFechar = { avisoSemVeiculosVisivel = false }
                )
            }
        }

        if (conviteLocalizacao) {
            ConviteLocalizacao(
                onAtivar = {
                    conviteLocalizacao = false
                    pedirPermissao.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        )
                    )
                },
                onFechar = { conviteLocalizacao = false },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 92.dp, start = 16.dp, end = 16.dp)
            )
        }

        BarraInferior(
            ocultarInativos = state.ocultarInativos,
            semConexao = state.semConexao,
            atualizando = state.atualizando,
            onLocalizacao = {
                temPermissaoLocal = temPermissaoLocalizacao(context)
                if (temPermissaoLocal) {
                    posicaoDoUsuario(context) { lat, lon ->
                        usuarioLat = lat; usuarioLon = lon
                        escopo.launch {
                            camera.animate(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), 15f))
                        }
                    }
                } else {
                    conviteLocalizacao = true
                }
            },
            onOcultar = vm::alternarOcultarInativos,
            onAtualizar = { vm.atualizarAgora() },
            onEscolher = { seletorModo = SeletorModo.LINHAS },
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

        if (seletorModo != null) {
            SeletorLinhasSheet(
                state = state,
                onAlternar = vm::alternarLinha,
                onBaixarGtfs = { confirmado -> vm.baixarGtfs(confirmado) },
                onLimparAvisoGtfs = vm::limparAvisoGtfs,
                onDefinirIntervalo = vm::definirIntervaloAtualizacao,
                onDefinirTema = vm::alternarTema,
                onAlternarOcultarInativos = vm::alternarOcultarInativos,
                onAlternarMostrarNomes = vm::alternarMostrarNomes,
                onAbrirGuia = { linha ->
                    vm.abrirGuiaLinha(linha)
                    seletorModo = null
                },
                modoInicial = seletorModo!!,
                onFechar = { seletorModo = null }
            )
        }

        if (state.linhaGuiaId != null) {
            LinhaGuiaSheet(
                linha = state.linhaGuiaRotulo ?: state.linhaGuiaCodigo.orEmpty(),
                paradas = state.paradasGuia,
                frequencias = state.frequenciasGuia,
                alertas = state.alertasParada.filter { it.linhaId == state.linhaGuiaId },
                carregando = state.carregandoGuia,
                onAlternarAlerta = vm::alternarAlertaParada,
                onFechar = vm::fecharGuiaLinha
            )
        }

        if (mostrarDetalhe && veiculoSelecionado != null) {
            VeiculoDetalheSheet(
                veiculo = veiculoSelecionado,
                indice = indiceDaLinha(state.selecionadas, veiculoSelecionado),
                escuro = escuro,
                seguindo = seguindoChave == veiculoSelecionado.chave,
                sinalAtrasado = state.semConexao || isSinalAtrasado(veiculoSelecionado),
                usuarioLat = usuarioLat,
                usuarioLon = usuarioLon,
                onFechar = { mostrarDetalhe = false },
                onSeguir = {
                    seguindoChave =
                        if (seguindoChave == veiculoSelecionado.chave) null else veiculoSelecionado.chave
                    mostrarDetalhe = false
                },
                onCompartilhar = { compartilharVeiculo(context, veiculoSelecionado) }
            )
        }
    }
}

/** Converte a posição do veículo para coordenadas de tela do mapa. */
private fun posicaoNaTela(camera: CameraPositionState, veiculo: Veiculo): Offset? {
    // Ler `position` cria a dependência de recomposição quando a câmera anda.
    camera.position
    val projecao = camera.projection ?: return null
    return runCatching {
        val ponto = projecao.toScreenLocation(LatLng(veiculo.latitude, veiculo.longitude))
        Offset(ponto.x.toFloat(), ponto.y.toFloat())
    }.getOrNull()
}

private fun descricaoSemVeiculos(state: UiState): String {
    val linha = state.selecionadas.firstOrNull()
    val nome = when (linha) {
        is LinhaSelecionada.Sppo -> state.rotasGtfs[linha.codigo.uppercase()]
        else -> null
    }
    val ultima = state.ultimaAtualizacaoMs?.let { " · último às ${horaCurtaDoDia(it)}" } ?: ""
    return (nome ?: "Sem veículos reportando") + ultima
}

private fun chaveDaLinha(v: Veiculo, state: UiState): String? =
    state.selecionadas.firstOrNull { linha ->
        when (linha) {
            is LinhaSelecionada.Sppo -> v.fonte == Fonte.SPPO && linha.codigo.equals(v.linhaCodigo, true)
            is LinhaSelecionada.Brt -> v.fonte == Fonte.BRT &&
                (linha.codigo == null || linha.codigo.equals(v.linhaCodigo, true))
        }
    }?.chaveId

/**
 * Convite discreto para ligar a localização. Aparece só quando a ação do
 * usuário precisa dela — nunca como diálogo de abertura.
 */
@Composable
private fun ConviteLocalizacao(onAtivar: () -> Unit, onFechar: () -> Unit, modifier: Modifier = Modifier) {
    val tokens = LocalRioBusTokens.current
    CartaoRioBus(modifier = modifier, elevacao = 8.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(14.dp)) {
            Icon(Icons.Default.LocationOff, null, tint = tokens.textSecondary, modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text("Localização desligada", style = RioBusType.tituloOpcao, color = tokens.ink)
                TextoSecundario("Ative somente se quiser centralizar o mapa em você.", linhas = 2)
            }
            BotaoCompacto("Ativar", onAtivar)
            Icon(
                Icons.Default.Close,
                null,
                tint = tokens.textMuted,
                modifier = Modifier
                    .size(36.dp)
                    .clickable(onClick = onFechar)
                    .padding(8.dp)
                    .semantics { contentDescription = "Dispensar aviso de localização" }
            )
        }
    }
}

internal fun isSinalAtrasado(v: Veiculo, agoraMs: Long = System.currentTimeMillis()): Boolean =
    agoraMs - v.recebidoEmMs > 30_000

private fun compartilharVeiculo(context: Context, v: Veiculo) {
    val linha = when (v.fonte) {
        Fonte.SPPO -> LinhaSelecionada.Sppo(v.linhaCodigo)
        Fonte.BRT -> LinhaSelecionada.Brt(v.linhaCodigo)
    }
    val link = LinhaDeepLinkParser.criar(linha)
    val texto = buildString {
        append("RioBus RJ · linha ${v.linhaCodigo} · prefixo ${v.prefixo}")
        if (link != null) append("\n$link")
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, texto)
    }
    context.startActivity(Intent.createChooser(intent, "Compartilhar veículo"))
}

@SuppressLint("MissingPermission")
private fun posicaoDoUsuario(context: Context, aoObter: (Double, Double) -> Unit) {
    LocationServices.getFusedLocationProviderClient(context)
        .getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
        .addOnSuccessListener { loc -> if (loc != null) aoObter(loc.latitude, loc.longitude) }
}

private fun temPermissaoLocalizacao(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

internal fun tempoDesdePing(recebidoEmMs: Long, agoraMs: Long = System.currentTimeMillis()): String {
    val segundos = ((agoraMs - recebidoEmMs).coerceAtLeast(0) / 1_000)
    return when {
        segundos < 60 -> "${segundos}s"
        segundos < 3_600 -> "${segundos / 60} min"
        else -> "—"
    }
}
