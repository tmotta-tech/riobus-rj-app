package br.com.riobusrj.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Estado da rede, usado para ADAPTAR o polling (economia em 3G/4G). */
data class EstadoRede(
    val conectado: Boolean,
    /** true em dados móveis / hotspot medido → intervalos de polling maiores. */
    val medida: Boolean
)

/** Abstração do monitor de rede — permite fake nos testes do ViewModel. */
interface RedeMonitor {
    val estado: Flow<EstadoRede>

    /**
     * Pede uma releitura do estado real da rede.
     *
     * Existe para o retorno ao primeiro plano: um callback perdido enquanto a
     * tela estava apagada deixava o app preso em "sem conexão".
     */
    fun revalidar() = Unit
}

/**
 * O que interessa de `NetworkCapabilities`, como dado puro.
 *
 * `NetworkCapabilities` não é construível num teste de JVM, então a regra de
 * decisão mora em [estadoDeRede], que só vê estes dois booleanos.
 */
internal data class CapacidadesRede(
    val temInternet: Boolean,
    val medida: Boolean
)

/**
 * Decide o estado a partir das redes conhecidas.
 *
 * Basta **uma** rede com internet para o app se considerar conectado. Exigir
 * `VALIDATED` deixaria portal cativo e validação lenta parecendo queda — e o
 * custo de tentar e falhar é um ciclo de polling, muito menor que o de ficar
 * preso em "sem conexão".
 *
 * `medida` só é verdade quando TODAS as redes utilizáveis são medidas: havendo
 * Wi-Fi disponível, o tráfego tende a ir por ele.
 */
internal fun estadoDeRede(redes: Collection<CapacidadesRede>): EstadoRede {
    val usaveis = redes.filter { it.temInternet }
    if (usaveis.isEmpty()) return EstadoRede(conectado = false, medida = true)
    return EstadoRede(conectado = true, medida = usaveis.all { it.medida })
}

/**
 * Reconcilia as redes conhecidas com o que o sistema diz agora.
 *
 * Uma rede cuja consulta devolve `null` não existe mais e sai do mapa; as que
 * sobrevivem têm as capacidades ATUALIZADAS, não só preservadas.
 *
 * Isto fecha o buraco que sobrou da correção de 27/08. Recuperar callback
 * perdido apenas ADICIONANDO parecia a escolha segura, mas deixava rede morta
 * no mapa: com o processo congelado em segundo plano, o `onLost` do Wi-Fi pode
 * não chegar, e um Wi-Fi fantasma — que é `NOT_METERED` — faz
 * [estadoDeRede] concluir `medida = false` com o aparelho em dados móveis. O
 * app então voltava ao intervalo rápido de polling e liberava a sincronização
 * automática, que baixa os ~25 MB do GTFS, no plano de dados do usuário.
 *
 * Remover aqui não recria o bug original de falso "sem conexão": o sistema é a
 * autoridade sobre a existência da rede, e o único jeito de esvaziar o mapa é
 * o sistema afirmar que nenhuma das redes existe mais.
 */
internal fun <R> reconciliarRedes(
    conhecidas: Map<R, CapacidadesRede>,
    capacidadesAtuais: (R) -> CapacidadesRede?
): Map<R, CapacidadesRede> = conhecidas.keys
    .mapNotNull { rede -> capacidadesAtuais(rede)?.let { rede to it } }
    .toMap()

private fun NetworkCapabilities.paraCapacidades() = CapacidadesRede(
    temInternet = hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
    medida = !hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
)

class NetworkMonitor(context: Context) : RedeMonitor {

    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val revalidacoes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    override fun revalidar() { revalidacoes.tryEmit(Unit) }

    /**
     * Estado reativo da rede.
     *
     * Cada callback traz a rede e as capacidades DELE, e é isso que alimenta o
     * mapa — nunca uma releitura de `cm.activeNetwork`. Essa releitura era o bug:
     * `onAvailable` chega antes de `activeNetwork` trocar, então o estado
     * recalculado saía "desconectado" de novo, `distinctUntilChanged` engolia por
     * ser igual ao anterior, e sem outro callback o app não voltava mais.
     */
    override val estado: Flow<EstadoRede> = callbackFlow {
        // `redes` é escrito por DUAS threads: a do sistema, que entrega os
        // callbacks, e a corrotina que atende `revalidar()`. Toda leitura e toda
        // escrita passam por `trava`. Sem isso, o `clear()`+`putAll()` da
        // reconciliação abre uma janela em que o mapa está vazio — "sem conexão"
        // piscando ao voltar à tela — e um HashMap escrito em paralelo pode
        // corromper ou lançar ConcurrentModificationException no `values`.
        val trava = Any()
        val redes = mutableMapOf<Network, CapacidadesRede>()

        fun publicar() {
            val instantaneo = synchronized(trava) { redes.values.toList() }
            trySend(estadoDeRede(instantaneo))
        }

        /** Recupera um `onCapabilitiesChanged` perdido para a rede em uso. */
        fun semearDaRedeAtiva() {
            val ativa = cm.activeNetwork ?: return
            val caps = cm.getNetworkCapabilities(ativa) ?: return
            synchronized(trava) { redes[ativa] = caps.paraCapacidades() }
        }

        /** Ver [reconciliarRedes]: descarta rede morta e reatualiza a viva. */
        fun reconciliar() {
            // As consultas ao sistema ficam FORA da trava: são chamadas de
            // binder, e segurá-la durante elas travaria o callback do
            // ConnectivityThread.
            val conhecidas = synchronized(trava) { redes.toMap() }
            val vivas = reconciliarRedes(conhecidas) {
                cm.getNetworkCapabilities(it)?.paraCapacidades()
            }
            synchronized(trava) {
                redes.putAll(vivas)
                // Remove só o que EU provei morto. Uma rede que apareceu por
                // callback enquanto eu consultava o sistema não estava em
                // `conhecidas` e não pode ser derrubada por engano.
                for (rede in conhecidas.keys) if (rede !in vivas) redes.remove(rede)
            }
            semearDaRedeAtiva()
        }

        val callback = object : ConnectivityManager.NetworkCallback() {
            // onCapabilitiesChanged sempre chega logo após onAvailable e traz mais
            // informação, então cobre os dois casos.
            override fun onCapabilitiesChanged(rede: Network, caps: NetworkCapabilities) {
                synchronized(trava) { redes[rede] = caps.paraCapacidades() }
                publicar()
            }

            override fun onLost(rede: Network) {
                synchronized(trava) { redes.remove(rede) }
                publicar()
            }
        }

        semearDaRedeAtiva()
        publicar()
        cm.registerNetworkCallback(
            NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build(),
            callback
        )

        val revalidacao = launch {
            revalidacoes.collect {
                reconciliar()
                publicar()
            }
        }

        awaitClose {
            revalidacao.cancel()
            cm.unregisterNetworkCallback(callback)
        }
    }.distinctUntilChanged()
}
