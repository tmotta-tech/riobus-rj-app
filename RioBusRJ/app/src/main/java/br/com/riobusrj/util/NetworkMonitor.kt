package br.com.riobusrj.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Estado da rede, usado para ADAPTAR o polling (economia em 3G/4G). */
data class EstadoRede(
    val conectado: Boolean,
    /** true em dados móveis / hotspot medido → intervalos de polling maiores. */
    val medida: Boolean
)

/** Abstração do monitor de rede — permite fake nos testes do ViewModel. */
interface RedeMonitor {
    val estado: Flow<EstadoRede>
}

class NetworkMonitor(context: Context) : RedeMonitor {

    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    fun estadoAtual(): EstadoRede {
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val conectado = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true ||
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        return EstadoRede(conectado = conectado, medida = cm.isActiveNetworkMetered)
    }

    /** Flow reativo: o ViewModel ajusta o ritmo de polling quando a rede muda. */
    override val estado: Flow<EstadoRede> = callbackFlow {
        trySend(estadoAtual())
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(estadoAtual()) }
            override fun onLost(network: Network) { trySend(estadoAtual()) }
            override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) {
                trySend(estadoAtual())
            }
        }
        cm.registerNetworkCallback(NetworkRequest.Builder().build(), callback)
        awaitClose { cm.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()
}
