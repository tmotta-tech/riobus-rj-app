package br.com.riobusrj.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import br.com.riobusrj.MainActivity
import br.com.riobusrj.R
import br.com.riobusrj.RioBusApp
import br.com.riobusrj.alerta.AlertaChegadaService
import kotlinx.coroutines.CancellationException
import java.io.IOException

/**
 * Baixa o APK anunciado pelo manifesto, verifica hash + assinatura, e só
 * então marca a atualização como "pronta" (persistida em [br.com.riobusrj.data.local.AtualizacaoStore]).
 * Uma falha em qualquer etapa apaga o arquivo — nunca deixa um APK
 * parcialmente confiável no disco.
 */
class AtualizacaoDownloadWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val versionCodeEsperado = inputData.getInt(AtualizacaoScheduler.CHAVE_VERSION_CODE, -1)
        if (versionCodeEsperado <= 0) return Result.failure()
        val app = applicationContext as RioBusApp
        val repo = app.atualizacaoRepository

        return try {
            val manifesto = repo.buscarManifesto()
                ?: return Result.failure(erro("Manifesto indisponível"))
            if (manifesto.versionCode != versionCodeEsperado) {
                // O servidor publicou outra versão entre o agendamento e a
                // execução: descarta esta rodada, a próxima verificação pega a atual.
                return Result.success()
            }

            val arquivo = repo.baixar(manifesto) { percentual ->
                setProgress(workDataOf(CHAVE_PROGRESSO to percentual, CHAVE_VERSION_CODE_PROGRESSO to manifesto.versionCode))
            }

            if (!repo.shaConfere(arquivo, manifesto.sha256)) {
                repo.descartar(manifesto.versionCode)
                app.atualizacaoStore.marcarFalhaInstalacao()
                return Result.failure(erro("Verificação de integridade falhou"))
            }
            if (!repo.apkValidoParaInstalar(arquivo, manifesto)) {
                repo.descartar(manifesto.versionCode)
                app.atualizacaoStore.marcarFalhaInstalacao()
                return Result.failure(erro("Verificação do pacote falhou"))
            }

            app.atualizacaoStore.salvarPronta(
                AtualizacaoEstado.Pronta(
                    versionCode = manifesto.versionCode,
                    versionName = manifesto.versionName,
                    caminhoArquivo = arquivo.absolutePath,
                    tamanhoBytes = manifesto.size,
                    notas = manifesto.notes
                )
            )
            notificarPronta(manifesto)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            if (runAttemptCount < MAX_TENTATIVAS) Result.retry() else Result.failure(erro("Falha de rede"))
        } catch (e: Exception) {
            Result.failure(erro("Falha inesperada"))
        }
    }

    private fun erro(mensagem: String): Data = workDataOf(CHAVE_ERRO to mensagem)

    private fun notificarPronta(manifesto: AtualizacaoManifesto) {
        val context = applicationContext
        if (!AlertaChegadaService.podeNotificar(context)) return
        criarCanal(context)
        val abrirApp = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .setAction(ACAO_INSTALAR_ATUALIZACAO)
                .putExtra(EXTRA_VERSION_CODE, manifesto.versionCode)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notificacao = NotificationCompat.Builder(context, CANAL_ATUALIZACOES)
            .setSmallIcon(R.drawable.ic_stat_onibus)
            .setContentTitle(context.getString(R.string.atualizacao_notif_titulo, manifesto.versionName))
            .setContentText(context.getString(R.string.atualizacao_notif_texto))
            .setAutoCancel(true)
            .setContentIntent(abrirApp)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(ID_NOTIFICACAO, notificacao)
        } catch (_: SecurityException) {
            // Permissão revogada entre a checagem e o aviso.
        }
    }

    private fun criarCanal(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val gerenciador = context.getSystemService(NotificationManager::class.java) ?: return
        gerenciador.createNotificationChannel(
            NotificationChannel(
                CANAL_ATUALIZACOES,
                context.getString(R.string.notif_canal_atualizacoes),
                NotificationManager.IMPORTANCE_DEFAULT
            )
        )
    }

    companion object {
        const val ACAO_INSTALAR_ATUALIZACAO = "br.com.riobusrj.update.INSTALAR_ATUALIZACAO"
        const val EXTRA_VERSION_CODE = "br.com.riobusrj.update.VERSION_CODE"
        private const val MAX_TENTATIVAS = 3
        private const val ID_NOTIFICACAO = 4301
        private const val CANAL_ATUALIZACOES = "atualizacoes_app"
        const val CHAVE_PROGRESSO = "progresso"
        const val CHAVE_VERSION_CODE_PROGRESSO = "versionCodeProgresso"
        const val CHAVE_ERRO = "erro"
    }
}
