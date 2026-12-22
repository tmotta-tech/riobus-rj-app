package br.com.riobusrj.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DepartureBoard
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Traffic
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import br.com.riobusrj.R
import br.com.riobusrj.ui.theme.LocalRioBusTokens
import br.com.riobusrj.ui.theme.RioBusType

/** Uma linha do "o que há de novo": ícone no círculo `cardAlt` + frase curta. */
data class ItemNovidade(val icone: ImageVector, @StringRes val texto: Int)

/** Notas curtas de uma versão, mostradas uma vez depois de atualizar. */
data class NotasDaVersao(val versionCode: Int, val versionName: String, val itens: List<ItemNovidade>)

/** Só versões com notas escritas; as demais atualizam em silêncio. */
private val NOTAS = listOf(
    NotasDaVersao(
        16, "2.1.0",
        listOf(
            ItemNovidade(Icons.Default.Schedule, R.string.novidades_16_previsao),
            ItemNovidade(Icons.Default.DepartureBoard, R.string.novidades_16_cartao),
            ItemNovidade(Icons.Default.TouchApp, R.string.novidades_16_detro),
            ItemNovidade(Icons.Default.Navigation, R.string.novidades_16_sentido),
            ItemNovidade(Icons.Default.Traffic, R.string.novidades_16_transito)
        )
    )
).associateBy { it.versionCode }

internal fun notasDaVersao(versionCode: Int): NotasDaVersao? = NOTAS[versionCode]

internal fun deveMostrarNovidades(vista: Int?, atual: Int, instalacaoNova: Boolean): Boolean =
    if (vista == null) !instalacaoNova else vista < atual

/**
 * Mesmo desenho do cartão de primeiro uso: superfície `card`, borda de
 * 1,5 dp, raio de estado, gota no círculo, título de estado e botão primário.
 */
@Composable
internal fun DialogoNovidades(notas: NotasDaVersao, onFechar: () -> Unit) {
    val tokens = LocalRioBusTokens.current
    Dialog(onDismissRequest = onFechar) {
        Surface(
            color = tokens.card,
            shape = RioBusShape.cartaoEstado,
            shadowElevation = 14.dp,
            border = BorderStroke(BordaCartao, tokens.border)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(start = 22.dp, end = 22.dp, top = 28.dp, bottom = 22.dp)
            ) {
                Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(52.dp).background(tokens.cardAlt, CircleShape))
                    Gota(cor = corDeDestaquePadrao(), lado = 24.dp, rumoGraus = 35f, contorno = 2.5.dp, miolo = 8.dp)
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    stringResource(R.string.novidades_titulo),
                    style = RioBusType.tituloEstado,
                    color = tokens.ink,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() }
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.novidades_versao, notas.versionName),
                    style = RioBusType.corpo,
                    color = tokens.textSecondary,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(20.dp))
                Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth()) {
                    notas.itens.forEach { item ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(36.dp).background(tokens.cardAlt, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(item.icone, null, tint = tokens.textSecondary, modifier = Modifier.size(20.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(stringResource(item.texto), style = RioBusType.corpo, color = tokens.ink)
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
                BotaoPrimario(
                    texto = stringResource(R.string.dica_entendi),
                    onClick = onFechar,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
