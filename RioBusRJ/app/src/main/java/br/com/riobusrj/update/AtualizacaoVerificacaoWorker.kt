package br.com.riobusrj.update

import android.content.Context
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import br.com.riobusrj.BuildConfig
import br.com.riobusrj.RioBusApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/**
 * Roda a cada ~12 h (mais a checagem manual "Verificar agora"): busca o
 * manifesto no Worker e, se houver uma versão nova compatível, enfileira o
 * download. Nunca baixa nada ele mesmo — só decide e delega.
 */
class AtualizacaoVerificacaoWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (!BuildConfig.AUTO_UPDATE_ENABLED) return Result.success()
        val app = applicationContext as RioBusApp
        return try {
            val manifesto = app.atualizacaoRepository.buscarManifesto()
            app.atualizacaoStore.salvarUltimaVerificacao(System.currentTimeMillis())
            if (manifesto == null) return Result.success()

            val versionCodeInstalado = versionCodeInstalado(app)
            val prontaAtual = app.atualizacaoStore.pronta.first()
            if (AtualizacaoPolicy.arquivoBaixadoEstaObsoleto(versionCodeInstalado, manifesto.versionCode)) {
                return Result.success()
            }
            val deveBaixar = AtualizacaoPolicy.deveEnfileirarDownload(
                manifesto = manifesto,
                versionCodeInstalado = versionCodeInstalado,
                sdkDispositivo = Build.VERSION.SDK_INT,
                versionCodeJaBaixado = prontaAtual?.versionCode,
                downloadEmAndamento = false // enqueueUniqueWork(KEEP) evita duplicar
            )
            if (deveBaixar) {
                AtualizacaoScheduler.baixar(applicationContext, manifesto.versionCode, forcadoPeloUsuario = false)
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (runAttemptCount < MAX_TENTATIVAS) Result.retry() else Result.failure()
        }
    }

    private fun versionCodeInstalado(app: RioBusApp): Int {
        val pm = app.packageManager
        val info = pm.getPackageInfo(app.packageName, 0)
        return PackageInfoCompat.getLongVersionCode(info).toInt()
    }

    companion object {
        private const val MAX_TENTATIVAS = 3
    }
}
