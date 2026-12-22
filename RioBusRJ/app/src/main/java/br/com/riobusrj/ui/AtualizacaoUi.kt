package br.com.riobusrj.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import br.com.riobusrj.R
import br.com.riobusrj.ui.theme.LocalRioBusEscuro
import br.com.riobusrj.ui.theme.LocalRioBusTokens
import br.com.riobusrj.ui.theme.RioBusType

/**
 * Aviso sobre o mapa quando uma versão nova já foi baixada (em segundo plano,
 * no Wi-Fi) e está pronta para instalar. Mesmo ícone e fundo de destaque da
 * linha "nova versão" das configurações, para as duas se reconhecerem.
 */
@Composable
internal fun AvisoAtualizacao(
    versionName: String,
    notas: String?,
    onInstalar: () -> Unit,
    onDetalhes: () -> Unit,
    onDispensar: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalRioBusTokens.current
    Surface(
        color = tokens.card,
        shape = RioBusShape.cartaoMedio,
        shadowElevation = 8.dp,
        border = if (LocalRioBusEscuro.current) BorderStroke(BordaCartao, tokens.border) else null,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(Modifier.background(tokens.novidadeFundo)) {
            Row(
                verticalAlignment = Alignment.Top,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onDetalhes)
                    .padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 4.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(40.dp).background(tokens.novidadeFundo, CircleShape)
                ) {
                    Icon(Icons.Default.NewReleases, null, tint = tokens.novidadeIcone, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.atualizacao_aviso_titulo, versionName),
                        style = RioBusType.tituloConfig,
                        color = tokens.ink,
                        modifier = Modifier.semantics { heading() }
                    )
                    TextoSecundario(
                        notas?.takeIf { it.isNotBlank() } ?: stringResource(R.string.atualizacao_aviso_texto),
                        estilo = RioBusType.subConfig,
                        linhas = 3,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 12.dp, bottom = 10.dp)
            ) {
                TextButton(onClick = onDispensar, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.atualizacao_aviso_agora_nao), style = RioBusType.botao, color = tokens.textSecondary)
                }
                BotaoCompacto(texto = stringResource(R.string.atualizacao_instalar), onClick = onInstalar)
            }
        }
    }
}

/** Confirmação antes de gastar dados móveis — mostra o tamanho aproximado do download. */
@Composable
fun DialogoConfirmarDownloadForcado(tamanhoBytes: Long, onConfirmar: () -> Unit, onCancelar: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancelar,
        title = { Text(stringResource(R.string.atualizacao_confirmar_titulo)) },
        text = { Text(stringResource(R.string.atualizacao_confirmar_mensagem, formatarBytes(tamanhoBytes))) },
        confirmButton = { TextButton(onClick = onConfirmar) { Text(stringResource(R.string.atualizacao_confirmar_baixar)) } },
        dismissButton = { TextButton(onClick = onCancelar) { Text(stringResource(R.string.atualizacao_confirmar_cancelar)) } }
    )
}

/** A atualização automática falhou: o navegador é o caminho que não depende do instalador do app. */
@Composable
fun DialogoFalhaInstalacao(aparelhoSamsung: Boolean, onBaixarPeloNavegador: () -> Unit, onCancelar: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancelar,
        title = { Text(stringResource(R.string.atualizacao_falha_titulo)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (aparelhoSamsung) Text(stringResource(R.string.atualizacao_falha_samsung))
                Text(stringResource(R.string.atualizacao_falha_mensagem))
            }
        },
        confirmButton = { TextButton(onClick = onBaixarPeloNavegador) { Text(stringResource(R.string.atualizacao_falha_baixar)) } },
        dismissButton = { TextButton(onClick = onCancelar) { Text(stringResource(R.string.atualizacao_falha_agora_nao)) } }
    )
}

/** Pede para abrir as configurações de "instalar apps desconhecidos" antes de instalar. */
@Composable
fun DialogoPermissaoInstalacao(onAbrirConfiguracoes: () -> Unit, onCancelar: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancelar,
        title = { Text(stringResource(R.string.atualizacao_permissao_titulo)) },
        text = { Text(stringResource(R.string.atualizacao_permissao_mensagem)) },
        confirmButton = { TextButton(onClick = onAbrirConfiguracoes) { Text(stringResource(R.string.atualizacao_permissao_abrir)) } },
        dismissButton = { TextButton(onClick = onCancelar) { Text(stringResource(R.string.atualizacao_permissao_cancelar)) } }
    )
}
