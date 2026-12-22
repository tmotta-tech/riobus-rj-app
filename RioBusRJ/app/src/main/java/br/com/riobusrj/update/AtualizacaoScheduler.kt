package br.com.riobusrj.update

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Único ponto que fala com o `WorkManager` para a autoatualização. Traduz as
 * decisões de [AtualizacaoPolicy] (testadas em JVM puro) para `Constraints` e
 * `WorkRequest` (que não são testáveis sem instrumentação) — mantendo essa
 * ponte a mais fina possível.
 */
object AtualizacaoScheduler {
    private const val TRABALHO_VERIFICACAO = "atualizacao_verificacao"
    private const val TRABALHO_VERIFICACAO_MANUAL = "atualizacao_verificacao_manual"
    internal const val TRABALHO_DOWNLOAD = "atualizacao_download"
    internal const val CHAVE_VERSION_CODE = "versionCode"
    internal const val CHAVE_FORCADO = "forcado"

    /** Chamado uma vez, na inicialização do app (`RioBusApp.onCreate`). */
    fun agendarVerificacaoPeriodica(context: Context) {
        val pedido = PeriodicWorkRequestBuilder<AtualizacaoVerificacaoWorker>(12, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            TRABALHO_VERIFICACAO,
            ExistingPeriodicWorkPolicy.KEEP,
            pedido
        )
    }

    /** Verificação manual ("Verificar agora"): substitui qualquer verificação pendente. */
    fun verificarAgora(context: Context) {
        val pedido = OneTimeWorkRequestBuilder<AtualizacaoVerificacaoWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            TRABALHO_VERIFICACAO_MANUAL,
            ExistingWorkPolicy.REPLACE,
            pedido
        )
    }

    /**
     * Enfileira o download. Automático (fundo de Wi-Fi) exige rede não-medida;
     * forçado pelo usuário nas Opções aceita qualquer rede. Não exige bateria
     * acima de 15%: um APK de ~3 MB no Wi-Fi termina em segundos, e exigir
     * `BatteryNotLow` travava o download até com o aparelho no carregador.
     */
    fun baixar(context: Context, versionCode: Int, forcadoPeloUsuario: Boolean) {
        val tipoRede = AtualizacaoPolicy.redeParaDownload(forcadoPeloUsuario)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(
                if (tipoRede == TipoRedeExigida.SOMENTE_WIFI) NetworkType.UNMETERED else NetworkType.CONNECTED
            )
            .build()
        val dados = Data.Builder()
            .putInt(CHAVE_VERSION_CODE, versionCode)
            .putBoolean(CHAVE_FORCADO, forcadoPeloUsuario)
            .build()
        val pedido = OneTimeWorkRequestBuilder<AtualizacaoDownloadWorker>()
            .setConstraints(constraints)
            .setInputData(dados)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        // Forçado pelo usuário SUBSTITUI qualquer download em curso (ele quer
        // dados móveis agora); o automático nunca interrompe um download que já
        // está rodando — só preenche a lacuna quando não há nenhum.
        val politica = if (forcadoPeloUsuario) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(context).enqueueUniqueWork(TRABALHO_DOWNLOAD, politica, pedido)
    }

    /** Observável do download em curso (ou do último terminado) para a UI. */
    fun progressoDownload(context: Context) = WorkManager.getInstance(context)
        .getWorkInfosForUniqueWorkFlow(TRABALHO_DOWNLOAD)
}
