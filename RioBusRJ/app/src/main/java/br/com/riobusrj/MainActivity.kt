package br.com.riobusrj

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import br.com.riobusrj.ui.MainViewModel
import br.com.riobusrj.ui.MapScreen
import br.com.riobusrj.ui.RelatorioCrashDialog
import br.com.riobusrj.ui.theme.RioBusTheme
import br.com.riobusrj.ui.theme.temaEscuroEfetivo
import br.com.riobusrj.update.AtualizacaoDownloadWorker

class MainActivity : ComponentActivity() {
    private var deepLinkPendente by mutableStateOf<String?>(null)
    private var atualizacaoPendente by mutableStateOf<Int?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        receberIntent(intent)
        setContent {
            val vm: MainViewModel = viewModel(factory = MainViewModel.Factory)
            val appState by vm.app.collectAsStateWithLifecycle()
            val escuro = temaEscuroEfetivo(appState.tema)

            LaunchedEffect(escuro) {
                WindowCompat.getInsetsController(window, window.decorView)
                    .aplicarAparenciaBarras(escuro)
            }

            LaunchedEffect(deepLinkPendente, appState.selecaoCarregada) {
                val link = deepLinkPendente
                if (link != null && appState.selecaoCarregada) {
                    vm.aplicarDeepLink(link)
                    deepLinkPendente = null
                }
            }

            RioBusTheme(escuro) {
                Surface {
                    MapScreen(
                        vm,
                        escuro,
                        atualizacaoPendente,
                        onAtualizacaoPendenteTratada = { atualizacaoPendente = null }
                    )
                    // Oferece o relatorio do ultimo fechamento inesperado, se houver.
                    RelatorioCrashDialog()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receberIntent(intent)
    }

    private fun receberIntent(entrada: Intent?) {
        if (entrada?.action == AtualizacaoDownloadWorker.ACAO_INSTALAR_ATUALIZACAO) {
            entrada.getIntExtra(AtualizacaoDownloadWorker.EXTRA_VERSION_CODE, 0)
                .takeIf { it > 0 }
                ?.let { atualizacaoPendente = it }
            // O evento já foi recebido; uma recriação da Activity não deve repetir a instalação.
            setIntent(Intent(entrada).apply {
                action = Intent.ACTION_MAIN
                removeExtra(AtualizacaoDownloadWorker.EXTRA_VERSION_CODE)
            })
        } else {
            deepLinkPendente = entrada?.dataString
        }
    }
}

internal fun WindowInsetsControllerCompat.aplicarAparenciaBarras(escuro: Boolean) {
    isAppearanceLightStatusBars = !escuro
    isAppearanceLightNavigationBars = !escuro
}
