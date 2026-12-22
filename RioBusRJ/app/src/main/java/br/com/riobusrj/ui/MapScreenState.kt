package br.com.riobusrj.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.core.content.edit
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import br.com.riobusrj.alerta.AlertaChegadaService
import br.com.riobusrj.alerta.AtualizacaoAoSairService
import br.com.riobusrj.data.model.Veiculo
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.CameraMoveStartedReason
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.rememberCameraPositionState
import kotlinx.coroutines.launch

/**
 * Estado de tela do mapa, fora do corpo do [MapScreen].
 *
 * Não é organização: eram doze `remember` e cinco efeitos misturados a toda a
 * árvore de composição, e ler o que dependia de quê exigia percorrer 300 linhas.
 * Agrupados por responsabilidade, cada bloco passa a caber na cabeça — e o
 * `MapScreen` volta a ser sobre layout.
 */

private val CENTRO_RIO_PADRAO = LatLng(-22.9068, -43.1729)

/**
 * Localização do usuário — sempre opcional.
 *
 * A posição é buscada **uma vez**, quando a permissão existe: o app precisa dela
 * apenas para "DE VOCÊ" e "CHEGA EM", não para rastrear ninguém. Nada disso sai
 * do aparelho.
 */
@Stable
internal class EstadoLocalizacao(
    temPermissaoInicial: Boolean,
    private val pedir: () -> Unit
) {
    var temPermissao by mutableStateOf(temPermissaoInicial)
        internal set
    var latitude by mutableStateOf<Double?>(null)
        internal set
    var longitude by mutableStateOf<Double?>(null)
        internal set

    /** Convite explicativo; nunca um diálogo do sistema logo na abertura. */
    var convite by mutableStateOf(false)

    fun solicitar() = pedir()
}

@Composable
internal fun rememberEstadoLocalizacao(camera: CameraPositionState): EstadoLocalizacao {
    val context = LocalContext.current
    val escopo = rememberCoroutineScope()
    var estado by remember { mutableStateOf<EstadoLocalizacao?>(null) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { concedidas ->
        val alvo = estado ?: return@rememberLauncherForActivityResult
        alvo.temPermissao = concedidas.values.any { it }
        alvo.convite = false
        if (alvo.temPermissao) {
            posicaoDoUsuario(context) { lat, lon ->
                alvo.latitude = lat
                alvo.longitude = lon
                escopo.launch {
                    camera.animate(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), 15f))
                }
            }
        }
    }

    val criado = remember(context) {
        EstadoLocalizacao(temPermissaoLocalizacao(context)) {
            launcher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        }
    }
    estado = criado

    LaunchedEffect(criado.temPermissao) {
        if (criado.temPermissao && criado.latitude == null) {
            posicaoDoUsuario(context) { lat, lon -> criado.latitude = lat; criado.longitude = lon }
        }
    }
    return criado
}

/**
 * Câmera do mapa e o veículo que ela está seguindo.
 *
 * Um gesto do usuário cancela o seguimento: quem arrasta o mapa quer olhar
 * outro lugar, e a câmera voltar sozinha ao ônibus seria briga com o dedo.
 */
@Stable
internal class EstadoCamera(val posicao: CameraPositionState) {
    var seguindoChave by mutableStateOf<String?>(null)

    fun pararDeSeguir() { seguindoChave = null }
}

/**
 * Última câmera, para "abrir onde você parou". SharedPreferences e não
 * DataStore: a posição precisa estar pronta no primeiro quadro do mapa, e
 * são três números.
 */
private const val PREFS_CAMERA = "mapa_camera"

private fun cameraSalva(context: Context): CameraPosition? {
    val p = context.getSharedPreferences(PREFS_CAMERA, Context.MODE_PRIVATE)
    if (!p.contains("lat")) return null
    return CameraPosition.fromLatLngZoom(
        LatLng(p.getFloat("lat", 0f).toDouble(), p.getFloat("lon", 0f).toDouble()),
        p.getFloat("zoom", 11f)
    )
}

private fun salvarCamera(context: Context, posicao: CameraPosition) {
    context.getSharedPreferences(PREFS_CAMERA, Context.MODE_PRIVATE).edit {
        putFloat("lat", posicao.target.latitude.toFloat())
        putFloat("lon", posicao.target.longitude.toFloat())
        putFloat("zoom", posicao.zoom)
    }
}

@Composable
internal fun rememberEstadoCamera(veiculos: Map<String, Veiculo>): EstadoCamera {
    val context = LocalContext.current
    val posicao = rememberCameraPositionState {
        position = cameraSalva(context) ?: CameraPosition.fromLatLngZoom(CENTRO_RIO_PADRAO, 11f)
    }
    val estado = remember(posicao) { EstadoCamera(posicao) }
    LaunchedEffect(posicao.isMoving) {
        if (!posicao.isMoving) salvarCamera(context, posicao.position)
    }
    val seguido = estado.seguindoChave?.let(veiculos::get)

    LaunchedEffect(estado.seguindoChave, seguido?.latitude, seguido?.longitude) {
        val v = seguido ?: return@LaunchedEffect
        posicao.animate(CameraUpdateFactory.newLatLng(LatLng(v.latitude, v.longitude)))
    }
    LaunchedEffect(posicao.isMoving, posicao.cameraMoveStartedReason) {
        val gesto = posicao.isMoving &&
            posicao.cameraMoveStartedReason == CameraMoveStartedReason.GESTURE
        if (gesto && estado.seguindoChave != null) estado.pararDeSeguir()
    }
    return estado
}

/**
 * Liga o polling ao ciclo de vida: para em background e recomeça ao voltar.
 *
 * É o que impede o app de consultar GPS com a tela apagada.
 */
@Composable
internal fun ObservarCicloDePolling(vm: MainViewModel) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, evento ->
            when (evento) {
                Lifecycle.Event.ON_START -> {
                    // O mapa reassume os alertas; o serviço de segundo plano sai de cena.
                    AlertaChegadaService.parar(context)
                    AtualizacaoAoSairService.parar(context)
                    // A rede pode ter mudado com a tela apagada, e o callback
                    // correspondente pode ter se perdido.
                    vm.revalidarRede()
                    vm.iniciarPolling()
                }
                Lifecycle.Event.ON_STOP -> {
                    vm.pararPolling()
                    // Rotação também passa por ON_STOP; aí o app nem saiu da tela.
                    if (context.findActivity()?.isChangingConfigurations != true) {
                        AtualizacaoAoSairService.iniciar(context, vm.consultaAoSair())
                        AlertaChegadaService.iniciar(context, vm.alertasParaSegundoPlano())
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

/** Estilos e preferência de animação; lidos uma vez, não a cada recomposição. */
@Composable
internal fun rememberAnimacoesAtivas(context: Context): Boolean = remember(context) {
    android.provider.Settings.Global.getFloat(
        context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f
    ) > 0f
}

/** A Activity por trás de um Context de Compose (pode vir embrulhado em ContextWrapper). */
internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
