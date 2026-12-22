package br.com.riobusrj.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat
import br.com.riobusrj.RioBusApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Recebe o status da sessão do `PackageInstaller` (registrado no manifesto,
 * não em runtime: a confirmação do usuário pode levar o processo do app a ser
 * encerrado entre o `commit()` e a resposta do sistema).
 */
class AtualizacaoInstalarReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AtualizacaoInstalador.ACAO_STATUS_INSTALACAO) return
        AtualizacaoInstalador.sistemaRespondeu()
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmacao = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirmacao != null) {
                    AtualizacaoInstalador.entregarConfirmacao(context, confirmacao)
                } else {
                    // Sem a tela de confirmação a instalação nunca prossegue.
                    encerrar(context, descartarApk = false, avisarFalha = true)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                AtualizacaoInstalador.confirmacaoResolvida()
                encerrar(context, descartarApk = true, avisarFalha = false)
            }
            else -> {
                AtualizacaoInstalador.confirmacaoResolvida()
                // Erro sanitizado (mensagem do próprio sistema, sem stacktrace nem
                // caminho de arquivo) — só para depuração futura via logcat.
                val mensagem = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                android.util.Log.w("AtualizacaoInstalar", "Instalação não concluída ($status): ${mensagem.orEmpty()}")
                // Cancelar na tela do sistema é escolha do usuário, não falha.
                // Bloqueado ou sem espaço: o APK continua verificado e o cartão
                // "toque para instalar" permanece, sem obrigar outro download.
                if (status != PackageInstaller.STATUS_FAILURE_ABORTED) {
                    encerrar(context, descartarApk = falhaDefinitiva(status), avisarFalha = true)
                }
            }
        }
    }

    /** Só descarta o APK quando ele próprio nunca vai instalar neste aparelho. */
    private fun falhaDefinitiva(status: Int): Boolean = status == PackageInstaller.STATUS_FAILURE_INVALID ||
        status == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ||
        status == PackageInstaller.STATUS_FAILURE_CONFLICT

    /**
     * [descartarApk]: o `.apk` verificado não serve mais (instalado, ou precisa
     * ser baixado de novo) e some do disco e do estado "pronta".
     * [avisarFalha]: a UI oferece o download pelo navegador na próxima vez que
     * estiver visível — a recusa do sistema nunca mais passa em silêncio.
     */
    private fun encerrar(context: Context, descartarApk: Boolean, avisarFalha: Boolean) {
        val pendingResult = goAsync()
        val app = context.applicationContext as RioBusApp
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (descartarApk) {
                    val pronta = app.atualizacaoStore.pronta.first()
                    if (pronta != null) {
                        app.atualizacaoRepository.descartar(pronta.versionCode)
                    }
                    app.atualizacaoStore.limparPronta()
                }
                if (avisarFalha) {
                    app.atualizacaoStore.marcarFalhaInstalacao()
                } else {
                    app.atualizacaoStore.limparFalhaInstalacao()
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
