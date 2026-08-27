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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import br.com.riobusrj.ui.MainViewModel
import br.com.riobusrj.ui.MapScreen
import br.com.riobusrj.ui.RelatorioCrashDialog
import br.com.riobusrj.ui.theme.RioBusTheme
import br.com.riobusrj.ui.theme.temaEscuroEfetivo

class MainActivity : ComponentActivity() {
    private var deepLinkPendente by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        deepLinkPendente = intent?.dataString
        setContent {
            val vm: MainViewModel = viewModel(factory = MainViewModel.Factory)
            val state by vm.state.collectAsStateWithLifecycle()
            val escuro = temaEscuroEfetivo(state.tema)

            // Ícones da barra de status legíveis nos dois temas
            LaunchedEffect(escuro) {
                WindowCompat.getInsetsController(window, window.decorView)
                    .isAppearanceLightStatusBars = !escuro
            }

            LaunchedEffect(deepLinkPendente, state.selecaoCarregada) {
                val link = deepLinkPendente
                if (link != null && state.selecaoCarregada) {
                    vm.aplicarDeepLink(link)
                    deepLinkPendente = null
                }
            }

            RioBusTheme(escuro) {
                Surface {
                    MapScreen(vm, escuro)
                    // Oferece o relatorio do ultimo fechamento inesperado, se houver.
                    RelatorioCrashDialog()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        deepLinkPendente = intent.dataString
    }
}
