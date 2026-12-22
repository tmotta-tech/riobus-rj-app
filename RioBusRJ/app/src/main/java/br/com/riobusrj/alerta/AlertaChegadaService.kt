package br.com.riobusrj.alerta

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import br.com.riobusrj.BuildConfig
import br.com.riobusrj.MainActivity
import br.com.riobusrj.R
import br.com.riobusrj.RioBusApp
import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.ResultadoWorker
import br.com.riobusrj.data.model.StatusFonte
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.repository.VeiculosRepo
import br.com.riobusrj.ui.AlertaChegadaPolicy
import br.com.riobusrj.ui.HistoricoPosicoes
import br.com.riobusrj.ui.chaveParadas
import br.com.riobusrj.ui.linhaDetroDoAlerta
import br.com.riobusrj.ui.textoChegada
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Mantém os alertas de chegada funcionando com o app fechado.
 *
 * Só existe entre o app ir para segundo plano e voltar (ou o prazo máximo
 * expirar): consulta apenas as linhas com alerta ligado, no mesmo intervalo do
 * mapa, e avisa por notificação quando um ônibus entra no raio da parada.
 */
class AlertaChegadaService : Service() {

    private val escopo = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var laco: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACAO_PARAR) {
            encerrar()
            return START_NOT_STICKY
        }
        criarCanais(this)
        ServiceCompat.startForeground(
            this,
            ID_ACOMPANHAMENTO,
            notificacaoAcompanhamento(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
        )
        val dentro = intent?.getStringArrayExtra(EXTRA_DENTRO)?.toSet().orEmpty()
        val intervalo = intent?.getIntExtra(EXTRA_INTERVALO, 15) ?: 15
        laco?.cancel()
        laco = escopo.launch { acompanhar(dentro, intervalo) }
        // Se o sistema matar o processo, não vale recriar: sem o app o usuário não sabe que está ativo.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        escopo.cancel()
        super.onDestroy()
    }

    private suspend fun acompanhar(dentroInicial: Set<String>, intervaloSegundos: Int) {
        val app = application as RioBusApp
        val alertas = app.favoritosStore.alertas.first()
        val consulta = AlertaSegundoPlanoPolicy.consulta(alertas)
        if (consulta.vazia) {
            encerrar()
            return
        }
        // Paradas das linhas com aviso: é com elas que o aviso sabe o sentido
        // do ônibus e se o ponto ainda está à frente. Sem GTFS, cai no raio.
        val paradasPorLinha = alertas.mapNotNull { alerta ->
            val fonte = AlertaChegadaPolicy.fonteDoAlerta(alerta) ?: return@mapNotNull null
            val paradas = try {
                app.gtfsRepository.paradasDaRota(alerta.linhaCodigo)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            chaveParadas(fonte, alerta.linhaCodigo) to paradas
        }.toMap()
        // Traçado de cada linha DETRO com lugar marcado, pela chave da linha:
        // é com ele que o aviso sabe se o ônibus vem e quanto falta.
        val tracadosDetro = alertas.filter { it.localMarcado && it.detroLinhas.isNotEmpty() }
            .groupBy { it.linhaId }
            .mapValues { (_, lista) ->
                val linhas = lista.flatMap { it.detroLinhas }.distinct().mapNotNull(::linhaDetroDoAlerta)
                try {
                    app.detroTracadoRepository.tracados(linhas).flatMap { it.segmentos }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            }
        val historico = HistoricoPosicoes()
        val inicio = SystemClock.elapsedRealtime()
        var dentro = dentroInicial
        var vistoDentroEmMs = emptyMap<String, Long>()
        val intervaloMs = AlertaSegundoPlanoPolicy.intervaloMs(intervaloSegundos)
        while (escopo.isActive && AlertaSegundoPlanoPolicy.deveContinuar(inicio, SystemClock.elapsedRealtime())) {
            val resultado = buscar(app.veiculosRepository, consulta)
            if (resultado != null) {
                val agora = System.currentTimeMillis()
                // As posições já vieram: guardá-las faz o mapa abrir atualizado.
                try {
                    app.retratoFrotaStore.incorporar(resultado.veiculos, agora)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Sem retrato, o mapa só busca ao abrir, como antes.
                }
                val anteriores = dentro
                val vistoAnterior = vistoDentroEmMs
                // Projeções nos percursos: fora da thread principal, que é a do escopo.
                val avaliacao = withContext(Dispatchers.Default) {
                    val medias = historico.registrar(resultado.veiculos)
                    AlertaChegadaPolicy.avaliar(
                        alertas,
                        resultado.veiculos,
                        anteriores,
                        agoraMs = agora,
                        statusFontes = resultado.statusFontes,
                        paradasPorLinha = paradasPorLinha,
                        velocidadesMedias = medias,
                        rumos = historico.rumos,
                        tracadosDetro = tracadosDetro,
                        vistoDentroEmMsAnterior = vistoAnterior
                    )
                }
                dentro = avaliacao.dentro
                vistoDentroEmMs = avaliacao.vistoDentroEmMs
                avaliacao.novos.forEach { notificarChegada(it, avaliacao.minutos[it.id]) }
            }
            delay(intervaloMs)
        }
        encerrar()
    }

    /** Worker primeiro (uma requisição para tudo); se falhar, as fontes diretas. */
    private suspend fun buscar(repo: VeiculosRepo, consulta: ConsultaAlertas): ResultadoWorker? {
        if (BuildConfig.WORKER_URL.isNotBlank()) {
            try {
                return repo.buscarViaWorker(
                    sppoCodigos = consulta.sppo,
                    brtTodos = consulta.brtTodos,
                    brtCodigos = consulta.brtCodigos,
                    detroLinhas = consulta.detro
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // cai para as fontes diretas
            }
        }
        val veiculos = mutableListOf<Veiculo>()
        val statusFontes = mutableMapOf<Fonte, StatusFonte>()
        var algumSucesso = false
        val agora = System.currentTimeMillis()

        if (consulta.sppo.isNotEmpty()) {
            try {
                val res = repo.buscarSppoDetalhado(consulta.sppo)
                veiculos += res.veiculos
                algumSucesso = true
                val estado = when {
                    res.coberturaParcial -> EstadoFonte.STALE
                    res.veiculos.isEmpty() -> EstadoFonte.EMPTY
                    else -> EstadoFonte.FRESH
                }
                statusFontes[Fonte.SPPO] = StatusFonte(estado, agora, res.veiculos.size)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                statusFontes[Fonte.SPPO] = StatusFonte(EstadoFonte.ERROR)
            }
        }

        if (consulta.detro.isNotEmpty()) {
            // O DETRO não tem acesso direto: marcar ERROR evita apagar estado de chegada.
            statusFontes[Fonte.DETRO] = StatusFonte(EstadoFonte.ERROR)
        }

        if (consulta.brtTodos || consulta.brtCodigos.isNotEmpty()) {
            if (consulta.brtTodos) {
                try {
                    val lista = repo.buscarBrt()
                    veiculos += lista
                    algumSucesso = true
                    statusFontes[Fonte.BRT] = StatusFonte(
                        if (lista.isEmpty()) EstadoFonte.EMPTY else EstadoFonte.FRESH,
                        agora,
                        lista.size
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    statusFontes[Fonte.BRT] = StatusFonte(EstadoFonte.ERROR)
                }
            } else {
                var brtOk = false
                var brtFalhou = false
                val brtVeiculos = mutableListOf<Veiculo>()
                for (codigo in consulta.brtCodigos) {
                    try {
                        brtVeiculos += repo.buscarBrt(codigo)
                        brtOk = true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        brtFalhou = true
                    }
                }
                veiculos += brtVeiculos
                if (brtOk) algumSucesso = true
                val estado = when {
                    !brtOk -> EstadoFonte.ERROR
                    brtFalhou -> EstadoFonte.STALE
                    brtVeiculos.isEmpty() -> EstadoFonte.EMPTY
                    else -> EstadoFonte.FRESH
                }
                statusFontes[Fonte.BRT] = StatusFonte(estado, agora.takeIf { brtOk }, brtVeiculos.size)
            }
        }

        return if (algumSucesso || statusFontes.isNotEmpty()) {
            ResultadoWorker(veiculos, emptyList(), statusFontes)
        } else {
            null
        }
    }

    private fun notificarChegada(alerta: AlertaParada, minutos: Int?) {
        if (!podeNotificar(this)) return
        val notificacao = NotificationCompat.Builder(this, CANAL_CHEGADA)
            .setSmallIcon(R.drawable.ic_stat_onibus)
            .setContentTitle(getString(R.string.notif_chegada_titulo, alerta.linhaCodigo))
            .setContentText(textoChegada(this, alerta.linhaCodigo, alerta.paradaNome, minutos))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(abrirApp())
            .build()
        try {
            NotificationManagerCompat.from(this).notify(alerta.id.hashCode(), notificacao)
        } catch (_: SecurityException) {
            // Permissão revogada entre a checagem e o aviso.
        }
    }

    private fun notificacaoAcompanhamento() = NotificationCompat.Builder(this, CANAL_ACOMPANHAMENTO)
        .setSmallIcon(R.drawable.ic_stat_onibus)
        .setContentTitle(getString(R.string.notif_acompanhando_titulo))
        .setContentText(getString(R.string.notif_acompanhando_texto))
        .setOngoing(true)
        .setSilent(true)
        .setContentIntent(abrirApp())
        .addAction(
            0,
            getString(R.string.notif_acompanhando_parar),
            PendingIntent.getService(
                this,
                1,
                Intent(this, AlertaChegadaService::class.java).setAction(ACAO_PARAR),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        )
        .build()

    private fun abrirApp(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun encerrar() {
        laco?.cancel()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        private const val ACAO_PARAR = "br.com.riobusrj.alerta.PARAR"
        private const val EXTRA_DENTRO = "dentro"

        /** Se [iniciar] chegou a pedir o serviço e [parar] ainda não foi chamado. */
        @Volatile
        private var iniciado = false
        private const val EXTRA_INTERVALO = "intervalo"
        private const val ID_ACOMPANHAMENTO = 4201
        private const val CANAL_CHEGADA = "alertas_chegada"
        private const val CANAL_ACOMPANHAMENTO = "acompanhamento_alertas"

        /** Sem permissão de notificação o serviço não teria como avisar nada. */
        fun podeNotificar(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) return false
            return NotificationManagerCompat.from(context).areNotificationsEnabled()
        }

        /** Chamado quando o app sai da tela. Não faz nada se não houver alerta ou permissão. */
        internal fun iniciar(context: Context, estado: AlertasSegundoPlano?) {
            if (estado == null || !podeNotificar(context)) return
            val intent = Intent(context, AlertaChegadaService::class.java)
                .putExtra(EXTRA_DENTRO, estado.dentro.toTypedArray())
                .putExtra(EXTRA_INTERVALO, estado.intervaloSegundos)
            try {
                ContextCompat.startForegroundService(context, intent)
                iniciado = true
            } catch (_: IllegalStateException) {
                // Android 12+ pode recusar iniciar serviço em primeiro plano fora da janela
                // de transição; nesse caso o alerta volta a valer só com o app aberto.
            }
        }

        /**
         * Chamado quando o app volta à tela: o mapa reassume os alertas.
         *
         * Pela mesma razão do [AtualizacaoAoSairService.parar], não usa `stopService`:
         * parar antes do `startForeground` derruba o app.
         */
        fun parar(context: Context) {
            if (!iniciado) return
            iniciado = false
            try {
                context.startService(
                    Intent(context, AlertaChegadaService::class.java).setAction(ACAO_PARAR)
                )
            } catch (_: IllegalStateException) {
                // App ainda em segundo plano: o serviço segue até o usuário encerrar.
            }
        }

        private fun criarCanais(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val gerenciador = context.getSystemService(NotificationManager::class.java) ?: return
            gerenciador.createNotificationChannel(
                NotificationChannel(
                    CANAL_CHEGADA,
                    context.getString(R.string.notif_canal_chegada),
                    NotificationManager.IMPORTANCE_HIGH
                )
            )
            gerenciador.createNotificationChannel(
                NotificationChannel(
                    CANAL_ACOMPANHAMENTO,
                    context.getString(R.string.notif_canal_acompanhamento),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }
}
