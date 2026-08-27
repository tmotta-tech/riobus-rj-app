package br.com.riobusrj.ui

import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateValueAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.rememberUpdatedMarkerState
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.ui.theme.LocalReducedMotion
import br.com.riobusrj.util.CoresLinha
import br.com.riobusrj.util.MarkerIcons

private val LatLngConverter = TwoWayConverter<LatLng, AnimationVector2D>(
    convertToVector = { AnimationVector2D(it.latitude.toFloat(), it.longitude.toFloat()) },
    convertFromVector = { LatLng(it.v1.toDouble(), it.v2.toDouble()) }
)

/** Sem movimento há mais de 5 min conta como parado, mesmo sem velocidade zero. */
private const val PARADO_APOS_MS = 5 * 60_000L

@Composable
internal fun MapMarkerLayer(
    state: UiState,
    animacoesAtivas: Boolean,
    escuro: Boolean = false,
    selecionadoChave: String? = null,
    onMarkerClick: (String) -> Unit
) {
    val agoraMs = System.currentTimeMillis()
    val reduzMovimento = LocalReducedMotion.current
    val densidade = LocalDensity.current.density
    val cacheSetas = remember { HashMap<ChaveIcone, BitmapDescriptor>() }
    val cacheRotulos = remember { HashMap<ChaveRotulo, BitmapDescriptor>() }

    selecionarMarcadores(state.veiculos.values, state.ocultarInativos, agoraMs).forEach { veiculo ->
        key(veiculo.chave) {
            val indice = indiceDaLinha(state.selecionadas, veiculo)
            val cor = corDoVeiculo(veiculo, indice, escuro)
            val parado = veiculo.velocidadeKmh == 0.0 ||
                (veiculo.paradoDesdeMs != null && agoraMs - veiculo.paradoDesdeMs > PARADO_APOS_MS)
            val congelado = state.semConexao
            val selecionado = selecionadoChave == veiculo.chave

            val icone = cacheSetas.getOrPut(
                ChaveIcone(cor, escuro, selecionado, !parado, congelado, densidade)
            ) {
                MarkerIcons.seta(
                    corArgb = cor,
                    density = densidade,
                    escuro = escuro,
                    selecionado = selecionado,
                    movel = !parado,
                    congelado = congelado
                )
            }

            // Interpolar posição e rumo evita o "pisca" de direção entre pings.
            val posicao by animateValueAsState(
                targetValue = LatLng(veiculo.latitude, veiculo.longitude),
                typeConverter = LatLngConverter,
                animationSpec = tween(
                    durationMillis = if (animacoesAtivas && !reduzMovimento) 1_200 else 0,
                    easing = LinearEasing
                ),
                label = "posicao-${veiculo.chave}"
            )
            val rumo by animateFloatAsState(
                targetValue = veiculo.direcaoGraus ?: 0f,
                animationSpec = tween(if (animacoesAtivas && !reduzMovimento) 300 else 0),
                label = "rumo-${veiculo.chave}"
            )

            Marker(
                state = rememberUpdatedMarkerState(position = posicao),
                icon = icone,
                anchor = Offset(.5f, .5f),
                alpha = alphaMarcador(veiculo, agoraMs),
                rotation = rumo,
                flat = true,
                zIndex = if (selecionado) 2f else 1f,
                title = veiculo.linhaCodigo,
                snippet = veiculo.prefixo,
                onClick = { onMarkerClick(veiculo.chave); true }
            )

            // A etiqueta é um marcador separado e NÃO plano: se girasse junto
            // com a seta, o código ficaria de cabeça para baixo metade do tempo.
            if (state.mostrarNomes) {
                val rotulo = cacheRotulos.getOrPut(
                    ChaveRotulo(veiculo.linhaCodigo, cor, densidade)
                ) {
                    MarkerIcons.rotulo(
                        texto = veiculo.linhaCodigo,
                        corArgb = cor,
                        corTextoArgb = CoresLinha.textoSobre(cor),
                        density = densidade
                    )
                }
                Marker(
                    state = rememberUpdatedMarkerState(position = posicao),
                    icon = rotulo,
                    anchor = Offset(-.35f, .5f),
                    alpha = alphaMarcador(veiculo, agoraMs),
                    flat = false,
                    zIndex = 0f,
                    onClick = { onMarkerClick(veiculo.chave); true }
                )
            }
        }
    }
}

private data class ChaveIcone(
    val cor: Int,
    val escuro: Boolean,
    val selecionado: Boolean,
    val movel: Boolean,
    val congelado: Boolean,
    val densidade: Float
)

private data class ChaveRotulo(val texto: String, val cor: Int, val densidade: Float)

internal fun indiceDaLinha(selecionadas: List<LinhaSelecionada>, veiculo: Veiculo): Int =
    selecionadas.indexOfFirst { linha ->
        when (linha) {
            is LinhaSelecionada.Sppo -> veiculo.fonte == Fonte.SPPO &&
                linha.codigo.equals(veiculo.linhaCodigo, ignoreCase = true)
            is LinhaSelecionada.Brt -> veiculo.fonte == Fonte.BRT &&
                (linha.codigo == null || linha.codigo.equals(veiculo.linhaCodigo, ignoreCase = true))
        }
    }

internal fun corDoVeiculo(veiculo: Veiculo, indice: Int, escuro: Boolean): Int {
    if (indice < 0) return CoresLinha.argb(CoresLinha.hue(veiculo.fonte, veiculo.linhaCodigo), escuro)
    val selecao = when (veiculo.fonte) {
        Fonte.SPPO -> LinhaSelecionada.Sppo(veiculo.linhaCodigo)
        Fonte.BRT -> LinhaSelecionada.Brt(veiculo.linhaCodigo)
    }
    return CoresLinha.argbDaSelecao(selecao, indice, escuro)
}
