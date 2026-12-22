package br.com.riobusrj.ui

import android.content.Context
import android.content.Intent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import br.com.riobusrj.R
import br.com.riobusrj.util.CrashReporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Oferece o relatório do último fechamento inesperado.
 *
 * O [CrashReporter] gravava o stacktrace desde sempre, mas nada nunca lia o
 * arquivo: os relatórios só se acumulavam em `filesDir`, e na prática não havia
 * visibilidade nenhuma de crashes em produção. As strings deste diálogo já
 * existiam em `strings.xml` — só faltava ligá-lo.
 *
 * O envio é sempre uma escolha do usuário, por Intent de compartilhamento: o
 * app continua sem SDK de telemetria e sem mandar nada sozinho.
 */
@Composable
internal fun RelatorioCrashDialog() {
    val context = LocalContext.current
    var relatorio by remember { mutableStateOf<String?>(null) }
    var verificado by remember { mutableStateOf(false) }

    // Leitura de arquivo fora da main thread, e uma única vez por processo.
    LaunchedEffect(Unit) {
        if (verificado) return@LaunchedEffect
        verificado = true
        relatorio = withContext(Dispatchers.IO) { CrashReporter.relatorioPendente(context) }
    }

    val pendente = relatorio ?: return

    fun encerrar() {
        relatorio = null
        CrashReporter.limpar(context)
    }

    AlertDialog(
        onDismissRequest = { encerrar() },
        title = { Text(stringResource(R.string.crash_titulo)) },
        text = { Text(stringResource(R.string.crash_msg)) },
        confirmButton = {
            TextButton(onClick = {
                compartilharRelatorio(context, pendente)
                encerrar()
            }) {
                Text(stringResource(R.string.crash_compartilhar))
            }
        },
        dismissButton = {
            TextButton(onClick = { encerrar() }) {
                Text(stringResource(R.string.crash_descartar))
            }
        }
    )
}

internal fun compartilharRelatorio(context: Context, relatorio: String) {
    val envio = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.crash_titulo))
        putExtra(Intent.EXTRA_TEXT, relatorio)
    }
    context.startActivity(
        Intent.createChooser(envio, context.getString(R.string.crash_compartilhar))
    )
}
