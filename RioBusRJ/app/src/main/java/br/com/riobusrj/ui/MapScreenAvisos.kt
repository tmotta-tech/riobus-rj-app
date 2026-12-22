package br.com.riobusrj.ui

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.riobusrj.BuildConfig
import br.com.riobusrj.R
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.ui.theme.LocalRioBusTokens
import br.com.riobusrj.ui.theme.RioBusType
import br.com.riobusrj.update.AtualizacaoEstado
import br.com.riobusrj.update.AtualizacaoInstalador
import br.com.riobusrj.update.AtualizacaoViewModel
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.LatLng
import kotlinx.coroutines.launch

/**
 * "Abrir na minha localização": na primeira posição conhecida desta abertura,
 * a câmera vai até o usuário. Desligada, fica onde o mapa foi deixado.
 */
@Composable
internal fun AbrirNaLocalizacao(vm: MainViewModel, camera: EstadoCamera, local: EstadoLocalizacao) {
    val state by vm.state.collectAsStateWithLifecycle()
    var feito by rememberSaveable { mutableStateOf(false) }
    val lat = local.latitude
    val lon = local.longitude
    LaunchedEffect(lat, lon, state.abrirNaLocalizacao) {
        if (feito || lat == null || lon == null) return@LaunchedEffect
        feito = true
        if (state.abrirNaLocalizacao) {
            camera.posicao.animate(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), 15f))
        }
    }
}

/**
 * Avisos efêmeros numa Snackbar só.
 *
 * Antes eram três `LaunchedEffect` no corpo do `MapScreen`, cada um lendo um
 * campo do estado inteiro — então qualquer mudança de frota reavaliava as três
 * chaves. Aqui a fatia de mensagens é a única coisa observada.
 */
@Composable
internal fun AvisosEmSnackbar(
    vm: MainViewModel,
    snackbar: SnackbarHostState,
    onAtualizacaoObrigatoria: () -> Unit,
    onAbrirConfiguracoes: () -> Unit
) {
    val context = LocalContext.current
    val mensagens by vm.mensagens.collectAsStateWithLifecycle()

    // Versão abaixo da mínima do servidor: verifica a atualização na hora e o
    // aviso fica até a pessoa ir às configurações, onde ela é instalada.
    val textoAtualizacaoObrigatoria = stringResource(R.string.atualizacao_obrigatoria)
    val acaoAtualizacaoObrigatoria = stringResource(R.string.atualizacao_obrigatoria_acao)
    LaunchedEffect(mensagens.atualizacaoObrigatoria) {
        if (!mensagens.atualizacaoObrigatoria) return@LaunchedEffect
        onAtualizacaoObrigatoria()
        val resultado = snackbar.showSnackbar(
            message = textoAtualizacaoObrigatoria,
            actionLabel = acaoAtualizacaoObrigatoria,
            duration = SnackbarDuration.Indefinite
        )
        if (resultado == SnackbarResult.ActionPerformed) onAbrirConfiguracoes()
    }

    LaunchedEffect(mensagens.alertaChegada) {
        val m = mensagens.alertaChegada ?: return@LaunchedEffect
        snackbar.showSnackbar(m.texto(context))
        vm.consumirAlertaChegada()
    }
    // O erro do estado nunca chegava a lugar nenhum: quem atingia o limite de
    // linhas não recebia resposta alguma.
    LaunchedEffect(mensagens.erro) {
        val m = mensagens.erro ?: return@LaunchedEffect
        snackbar.showSnackbar(m.texto(context))
        vm.consumirErro()
    }
    LaunchedEffect(mensagens.operacional) {
        val m = mensagens.operacional ?: return@LaunchedEffect
        snackbar.showSnackbar(m)
    }
}

/** "O que mudou" uma vez, na primeira abertura depois de atualizar. */
@Composable
internal fun NovidadesDaVersao(vm: MainViewModel) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        vm.verificarNovidades(BuildConfig.VERSION_CODE, info.firstInstallTime == info.lastUpdateTime)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    state.novidades?.let { DialogoNovidades(it, onFechar = vm::novidadesVistas) }
}

/**
 * Uma vez só: com uma linha DETRO no mapa e nenhum lugar marcado, explica o
 * toque longo. Sem ela ninguém descobre o gesto — o DETRO não tem pontos.
 */
@Composable
internal fun DicaMarcarLugar(vm: MainViewModel, mapa: MapaState, snackbar: SnackbarHostState) {
    val texto = stringResource(R.string.dica_marcar_lugar)
    val acao = stringResource(R.string.dica_entendi)
    val mostrar = !mapa.dicaMarcarVista && mapa.locaisMarcados.isEmpty() &&
        mapa.selecionadas.any { it is LinhaSelecionada.Detro }
    LaunchedEffect(mostrar) {
        if (!mostrar) return@LaunchedEffect
        vm.dicaMarcarMostrada()
        snackbar.showSnackbar(
            message = texto,
            actionLabel = acao,
            duration = SnackbarDuration.Long
        )
    }
}

@Composable
internal fun FaixaSemConexaoConectada(vm: MainViewModel) {
    val cabecalho by vm.cabecalho.collectAsStateWithLifecycle()
    AnimatedVisibility(
        visible = cabecalho.semConexao,
        enter = fadeIn(tween(DURACAO_FAIXA_MS)),
        exit = fadeOut(tween(DURACAO_FAIXA_MS))
    ) {
        FaixaSemConexao(
            ultimaAtualizacaoMs = cabecalho.ultimaAtualizacaoMs,
            proximaTentativaSegundos = null,
            onTentar = vm::atualizarAgora
        )
    }
}

/**
 * Atualização baixada em segundo plano (no Wi-Fi) e pronta: ao abrir o app, o
 * aviso aparece sobre o mapa. "Agora não" some até a próxima abertura; a
 * instalação continua disponível nas configurações.
 */
@Composable
internal fun AvisoAtualizacaoConectado(atualizacaoVm: AtualizacaoViewModel, onAbrirConfiguracoes: () -> Unit) {
    val estado by atualizacaoVm.state.collectAsStateWithLifecycle()
    val pronta = estado.estado as? AtualizacaoEstado.Pronta
    AnimatedVisibility(
        visible = estado.habilitado && estado.mostrarBanner && pronta != null,
        enter = fadeIn(tween(DURACAO_FAIXA_MS)) +
            slideInVertically(tween(DURACAO_FOLHA_MS, easing = FastOutSlowInEasing)) { -it / 3 },
        exit = fadeOut(tween(DURACAO_FAIXA_MS))
    ) {
        val atual = pronta ?: return@AnimatedVisibility
        AvisoAtualizacao(
            versionName = atual.versionName,
            notas = atual.notas,
            onInstalar = { atualizacaoVm.instalar() },
            onDetalhes = onAbrirConfiguracoes,
            onDispensar = { atualizacaoVm.dispensarBanner(atual.versionCode) }
        )
    }
}

/**
 * Fluxo de permissão de instalação. Fica no nível da tela do mapa porque
 * precisa abrir a tela de sistema de "fontes desconhecidas" e voltar a
 * instalar — vale tanto para o "Instalar" das configurações quanto para o
 * toque na notificação.
 */
@Composable
internal fun PermissaoInstalacao(atualizacaoVm: AtualizacaoViewModel) {
    val estado by atualizacaoVm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val launcherPermissaoInstalacao = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        atualizacaoVm.permissaoInstalacaoTratada()
        if (AtualizacaoInstalador.podeInstalarDeFontesDesconhecidas(context)) {
            atualizacaoVm.instalar()
        }
    }

    if (estado.pedirPermissaoInstalacao) {
        DialogoPermissaoInstalacao(
            onAbrirConfiguracoes = {
                launcherPermissaoInstalacao.launch(
                    AtualizacaoInstalador.intentPermissaoFontesDesconhecidas(context)
                )
            },
            onCancelar = atualizacaoVm::permissaoInstalacaoTratada
        )
    }

    // A confirmação do sistema é aberta daqui (Activity visível), não do
    // receiver: só com a tela em primeiro plano o Android garante a abertura.
    val confirmacao by AtualizacaoInstalador.confirmacaoPendente.collectAsStateWithLifecycle()
    LaunchedEffect(confirmacao) {
        val intent = confirmacao ?: return@LaunchedEffect
        AtualizacaoInstalador.confirmacaoResolvida()
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            atualizacaoVm.registrarFalhaInstalacao()
        }
    }

    if (estado.instalacaoFalhou && !estado.pedirPermissaoInstalacao) {
        DialogoFalhaInstalacao(
            aparelhoSamsung = AtualizacaoInstalador.aparelhoSamsung,
            onBaixarPeloNavegador = {
                atualizacaoVm.falhaInstalacaoTratada()
                abrirDownloadPeloNavegador(context, atualizacaoVm)
            },
            onCancelar = atualizacaoVm::falhaInstalacaoTratada
        )
    }
}

internal fun abrirDownloadPeloNavegador(context: Context, atualizacaoVm: AtualizacaoViewModel) {
    try {
        context.startActivity(AtualizacaoInstalador.intentBaixarPeloNavegador())
    } catch (_: Exception) {
        atualizacaoVm.navegadorIndisponivel()
    }
}

/**
 * Convite discreto para ligar a localização. Aparece só quando a ação do
 * usuário precisa dela — nunca como diálogo de abertura.
 */
@Composable
internal fun ConviteLocalizacao(onAtivar: () -> Unit, onFechar: () -> Unit, modifier: Modifier = Modifier) {
    val tokens = LocalRioBusTokens.current
    CartaoRioBus(modifier = modifier, elevacao = 8.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(14.dp)) {
            Icon(Icons.Default.LocationOff, null, tint = tokens.textSecondary, modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(stringResource(R.string.local_desligada), style = RioBusType.tituloOpcao, color = tokens.ink)
                TextoSecundario(stringResource(R.string.local_explicacao), linhas = 2)
            }
            BotaoCompacto(stringResource(R.string.local_ativar_curto), onAtivar)
            // semantics{} nao e escopo @Composable: o texto sai antes.
            val descricaoDispensar = stringResource(R.string.local_dispensar)
            Icon(
                Icons.Default.Close,
                null,
                tint = tokens.textMuted,
                modifier = Modifier
                    .size(48.dp)
                    .clickable(onClick = onFechar)
                    .padding(12.dp)
                    .semantics { contentDescription = descricaoDispensar }
            )
        }
    }
}
