package br.com.riobusrj.alerta

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import br.com.riobusrj.MainActivity
import br.com.riobusrj.R
import br.com.riobusrj.RioBusApp
import br.com.riobusrj.ui.linhaDetroDoAlerta
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Opção "Continuar atualizando por 3 min ao sair": depois que o mapa sai da
 * tela, segue consultando as linhas selecionadas e grava as posições no
 * retrato da frota ([br.com.riobusrj.data.local.RetratoFrotaStore]). Ao voltar,
 * o mapa abre com elas.
 *
 * Precisa ser serviço em primeiro plano: no Android 14+ o sistema congela o
 * processo 10 s depois de o app ficar em cache, e nada mais roda. O tipo
 * `shortService` existe para isto — trabalho curto, cerca de 3 min, sem
 * permissão especial. Passou do prazo, o sistema chama [onTimeout] e o
 * serviço tem de parar ali mesmo.
 */
class AtualizacaoAoSairService : Service() {

    private val escopo = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var laco: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == ACAO_PARAR) {
            encerrar()
            return START_NOT_STICKY
        }
        criarCanal(this)
        ServiceCompat.startForeground(
            this,
            ID_NOTIFICACAO,
            notificacao(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
            } else {
                0
            }
        )
        val consulta = ConsultaAlertas(
            sppo = intent.getStringArrayExtra(EXTRA_SPPO)?.toSet().orEmpty(),
            brtCodigos = intent.getStringArrayExtra(EXTRA_BRT)?.toSet().orEmpty(),
            brtTodos = intent.getBooleanExtra(EXTRA_BRT_TODOS, false),
            detro = intent.getStringArrayExtra(EXTRA_DETRO).orEmpty().mapNotNull(::linhaDetroDoAlerta)
        )
        laco?.cancel()
        laco = escopo.launch { atualizar(consulta) }
        // Morto pelo sistema, não volta: só faz sentido logo depois de sair do app.
        return START_NOT_STICKY
    }

    private suspend fun atualizar(consulta: ConsultaAlertas) {
        if (consulta.vazia) {
            encerrar()
            return
        }
        val app = application as RioBusApp
        val prazo = PrazoAtualizacaoAoSair()
        // A primeira consulta espera um ciclo: o mapa acabou de buscar ao sair da tela.
        delay(INTERVALO_MS)
        while (escopo.isActive && prazo.ativo()) {
            try {
                val resultado = app.veiculosRepository.buscarViaWorker(
                    sppoCodigos = consulta.sppo,
                    brtTodos = consulta.brtTodos,
                    brtCodigos = consulta.brtCodigos,
                    detroLinhas = consulta.detro
                )
                app.retratoFrotaStore.incorporar(resultado.veiculos, System.currentTimeMillis())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Uma rodada perdida só deixa o retrato com a posição anterior.
            }
            delay(INTERVALO_MS)
        }
        encerrar()
    }

    /** Android 14: prazo do `shortService` esgotado. Parar já, senão vira ANR. */
    override fun onTimeout(startId: Int) {
        encerrar()
    }

    /** Android 15+: mesma coisa, com o tipo do serviço. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        encerrar()
    }

    override fun onDestroy() {
        escopo.cancel()
        super.onDestroy()
    }

    private fun encerrar() {
        laco?.cancel()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notificacao() = NotificationCompat.Builder(this, CANAL)
        .setSmallIcon(R.drawable.ic_stat_onibus)
        .setContentTitle(getString(R.string.notif_ao_sair_titulo))
        .setContentText(getString(R.string.notif_ao_sair_texto))
        .setOngoing(true)
        .setSilent(true)
        .setTimeoutAfter(DURACAO_MS + 5_000)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java)
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        )
        .build()

    companion object {
        /** Cada ônibus manda posição a cada ~30 s: consultar mais rápido aqui não traz nada. */
        private const val INTERVALO_MS = 30_000L
        private const val ID_NOTIFICACAO = 4401
        private const val CANAL = "atualizacao_ao_sair"
        private const val ACAO_PARAR = "br.com.riobusrj.alerta.PARAR_AO_SAIR"
        private const val EXTRA_SPPO = "sppo"

        /** Se [iniciar] chegou a pedir o serviço e [parar] ainda não foi chamado. */
        @Volatile
        private var iniciado = false
        private const val EXTRA_BRT = "brt"
        private const val EXTRA_BRT_TODOS = "brtTodos"
        private const val EXTRA_DETRO = "detro"

        /** Chamado quando o mapa sai da tela, com a opção ligada. */
        internal fun iniciar(context: Context, consulta: ConsultaAlertas?) {
            if (consulta == null || consulta.vazia) return
            val intent = Intent(context, AtualizacaoAoSairService::class.java)
                .putExtra(EXTRA_SPPO, consulta.sppo.toTypedArray())
                .putExtra(EXTRA_BRT, consulta.brtCodigos.toTypedArray())
                .putExtra(EXTRA_BRT_TODOS, consulta.brtTodos)
                .putExtra(
                    EXTRA_DETRO,
                    consulta.detro.map { "${it.idEmpresa}:${it.idInterno}:${it.codigoComercial}" }.toTypedArray()
                )
            try {
                ContextCompat.startForegroundService(context, intent)
                iniciado = true
            } catch (_: IllegalStateException) {
                // Android 12+ pode recusar fora da janela de transição: o mapa só abre como antes.
            }
        }

        /**
         * Chamado quando o mapa volta: ele mesmo assume as consultas.
         *
         * Não usa `stopService`: se o usuário volta logo depois de sair, o serviço
         * ainda não chamou `startForeground`, e parar nesse intervalo derruba o app
         * (ForegroundServiceDidNotStartInTimeException). O pedido de parada entra na
         * fila depois do início, que assim chega a ir para primeiro plano antes.
         */
        fun parar(context: Context) {
            if (!iniciado) return
            iniciado = false
            try {
                context.startService(
                    Intent(context, AtualizacaoAoSairService::class.java).setAction(ACAO_PARAR)
                )
            } catch (_: IllegalStateException) {
                // App ainda em segundo plano: o serviço encerra sozinho no prazo.
            }
        }

        private fun criarCanal(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(
                    CANAL,
                    context.getString(R.string.notif_canal_ao_sair),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }
}

/** Um pouco abaixo dos ~3 min do `shortService`, para encerrar antes do sistema. */
private const val DURACAO_MS = 170_000L

internal class PrazoAtualizacaoAoSair {
    private val inicio = SystemClock.elapsedRealtime()

    fun ativo(): Boolean = SystemClock.elapsedRealtime() - inicio < DURACAO_MS
}
