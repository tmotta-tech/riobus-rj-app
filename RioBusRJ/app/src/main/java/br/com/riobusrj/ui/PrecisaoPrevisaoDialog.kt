package br.com.riobusrj.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import br.com.riobusrj.R
import br.com.riobusrj.RioBusApp
import br.com.riobusrj.ui.theme.RioBusType
import kotlinx.coroutines.launch

/**
 * Quanto a previsão de chegada erra, medido no próprio aparelho
 * ([AvaliadorPrevisoes]). Serve para calibrar a faixa de minutos e a
 * antecedência do aviso com dado real. Sai do aparelho só pelo
 * compartilhamento, como o relatório de erro.
 */
@Composable
internal fun PrecisaoPrevisaoDialog(onFechar: () -> Unit) {
    val context = LocalContext.current
    val store = (context.applicationContext as RioBusApp).precisaoPrevisaoStore
    val escopo = rememberCoroutineScope()
    var texto by remember { mutableStateOf<String?>(null) }
    var confirmarZerar by remember { mutableStateOf(false) }
    val vazio = stringResource(R.string.precisao_vazio)

    LaunchedEffect(Unit) { texto = textoResumoPrecisao(store.todos()).ifEmpty { vazio } }

    if (confirmarZerar) {
        AlertDialog(
            onDismissRequest = { confirmarZerar = false },
            title = { Text(stringResource(R.string.precisao_zerar_titulo)) },
            text = { Text(stringResource(R.string.precisao_zerar_mensagem)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmarZerar = false
                    escopo.launch {
                        store.limpar()
                        texto = vazio
                    }
                }) { Text(stringResource(R.string.precisao_zerar)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmarZerar = false }) { Text(stringResource(R.string.seletor_agora_nao)) }
            }
        )
        return
    }

    val temDados = texto != null && texto != vazio
    AlertDialog(
        onDismissRequest = onFechar,
        title = { Text(stringResource(R.string.precisao_titulo)) },
        text = {
            Text(
                texto.orEmpty(),
                style = RioBusType.subConfigMono,
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())
            )
        },
        confirmButton = {
            TextButton(
                enabled = temDados,
                onClick = { escopo.launch { compartilharPrecisao(context, texto.orEmpty() + "\n\n" + store.csv()) } }
            ) { Text(stringResource(R.string.precisao_compartilhar)) }
        },
        dismissButton = {
            if (temDados) {
                TextButton(onClick = { confirmarZerar = true }) { Text(stringResource(R.string.precisao_zerar)) }
            } else {
                TextButton(onClick = onFechar) { Text(stringResource(R.string.licencas_fechar)) }
            }
        }
    )
}

private fun compartilharPrecisao(context: Context, conteudo: String) {
    val envio = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.precisao_titulo))
        putExtra(Intent.EXTRA_TEXT, conteudo)
    }
    context.startActivity(Intent.createChooser(envio, context.getString(R.string.precisao_compartilhar)))
}
