package br.com.riobusrj.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.riobusrj.R
import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.ui.theme.LocalRioBusTokens
import br.com.riobusrj.util.CoresLinha
import br.com.riobusrj.util.MarkerIcons
import com.google.android.gms.maps.model.Dash
import com.google.android.gms.maps.model.Gap
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.GoogleMapComposable
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polyline

/** Traço do DETRO reconstruído; uma lista só, para o Polyline não ver padrão "novo" a cada recomposição. */
private val PADRAO_TRACEJADO = listOf(Dash(24f), Gap(12f))

@Composable
@GoogleMapComposable
internal fun ConteudoDoMapa(
    vm: MainViewModel,
    animacoesAtivas: Boolean,
    escuro: Boolean,
    selecionadoChave: String?,
    zoomProximo: Boolean,
    rumoCamera: Float,
    onMarkerClick: (String) -> Unit,
    onLocalMarcadoClick: (AlertaParada) -> Unit
) {
    val mapa by vm.mapa.collectAsStateWithLifecycle()

    // `key` por linha: sem ela os `remember` seguem a posição na lista, e uma
    // linha entrando antes das outras reenviava a geometria de todas ao mapa.
    mapa.tracados.forEach { (linhaId, tracado) ->
        if (tracado.size >= 2) {
            val linha = mapa.selecionadas.firstOrNull { it.chaveId == linhaId } ?: return@forEach
            val indice = mapa.selecionadas.indexOfFirst { it.chaveId == linhaId }
            key("gtfs", linhaId) {
                val pontos = remember(tracado) { tracado.map { LatLng(it.first, it.second) } }
                Polyline(
                    points = pontos,
                    color = Color(CoresLinha.argbDaSelecao(linha, indice, escuro)).copy(alpha = .55f),
                    width = 7f
                )
            }
        }
    }
    mapa.tracadosDetro.forEach { (linhaId, segmentos) ->
        val linha = mapa.selecionadas.firstOrNull { it.chaveId == linhaId }
            ?: return@forEach
        val indice = mapa.selecionadas.indexOfFirst { it.chaveId == linhaId }
        segmentos.forEachIndexed { segmentoIndex, segmento ->
            if (segmento.pontos.size >= 2) {
                key("detro", linhaId, segmentoIndex) {
                    val pontos = remember(segmento) {
                        segmento.pontos.map { LatLng(it.latitude, it.longitude) }
                    }
                    val tracejado = segmento.proveniencia.estiloVisual() == EstiloVisualTracado.TRACEJADO
                    Polyline(
                        points = pontos,
                        color = Color(CoresLinha.argbDaSelecao(linha, indice, escuro)).copy(
                            alpha = if (tracejado) .42f else .68f
                        ),
                        width = if (tracejado) 6f else 8f,
                        pattern = if (tracejado) PADRAO_TRACEJADO else null
                    )
                }
            }
        }
    }
    val densidadeTela = LocalDensity.current.density
    val corNeutra = LocalRioBusTokens.current.ink.toArgb()
    mapa.locaisMarcados.forEach { alerta ->
        key("local", alerta.id) {
            val estado = remember(alerta.id) { MarkerState(LatLng(alerta.latitude, alerta.longitude)) }
            val indice = mapa.selecionadas.indexOfFirst { it.chaveId == alerta.linhaId }
            // Na cor da linha, como os ônibus e o traçado dela; fora da seleção, neutro.
            val cor = mapa.selecionadas.getOrNull(indice)?.let { CoresLinha.argbDaSelecao(it, indice, escuro) } ?: corNeutra
            val pino = remember(cor, escuro, densidadeTela) { MarkerIcons.pino(cor, densidadeTela, escuro) }
            Marker(
                state = estado,
                title = alerta.paradaNome.ifBlank { stringResource(R.string.local_marcado) },
                snippet = alerta.linhaCodigo,
                icon = pino.icone,
                anchor = Offset(.5f, pino.ancoraY),
                zIndex = 1f,
                onClick = { onLocalMarcadoClick(alerta); true }
            )
        }
    }
    MapMarkerLayer(
        state = mapa,
        animacoesAtivas = animacoesAtivas,
        escuro = escuro,
        selecionadoChave = selecionadoChave,
        zoomProximo = zoomProximo,
        rumoCamera = rumoCamera,
        onMarkerClick = onMarkerClick
    )
}
