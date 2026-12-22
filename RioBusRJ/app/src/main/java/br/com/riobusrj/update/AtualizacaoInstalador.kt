package br.com.riobusrj.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.provider.Settings
import androidx.core.net.toUri
import br.com.riobusrj.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.IOException

/**
 * Instala o APK verificado via `PackageInstaller` — sem `FileProvider`: o
 * conteúdo é escrito direto na sessão, então o instalador do sistema nunca
 * precisa de acesso a um `content://` nosso.
 */
object AtualizacaoInstalador {
    const val ACAO_STATUS_INSTALACAO = "br.com.riobusrj.update.ACAO_STATUS_INSTALACAO"

    /** Abaixo do Android 8 não existe a checagem "fontes desconhecidas" por app. */
    fun podeInstalarDeFontesDesconhecidas(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    /** Chamado só quando [podeInstalarDeFontesDesconhecidas] já deu false (API 26+ nesse caso). */
    @Suppress("InlinedApi")
    fun intentPermissaoFontesDesconhecidas(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            "package:${context.packageName}".toUri()
        )

    /**
     * Link fixo do Worker para o APK mais recente, aberto no navegador: o
     * caminho de atualização que não passa por nada deste pacote — é o que
     * sobra quando o download, a verificação ou o instalador falham.
     */
    fun intentBaixarPeloNavegador(): Intent =
        Intent(Intent.ACTION_VIEW, "${BuildConfig.WORKER_URL}/app/baixar".toUri())

    /** Em Galaxy o "Bloqueador automático" barra instalação fora das lojas, inclusive atualização. */
    val aparelhoSamsung: Boolean get() = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    /**
     * Quantas respostas o sistema já deu a sessões de instalação neste
     * processo. Quem dispara a instalação compara o antes e o depois: se o
     * número não andou, o sistema engoliu o pedido sem dizer nada.
     */
    @Volatile
    var respostasDoSistema: Int = 0
        private set

    /** Chamado pelo receiver a cada status recebido, qualquer que seja. */
    fun sistemaRespondeu() {
        respostasDoSistema++
    }

    private val _confirmacaoPendente = MutableStateFlow<Intent?>(null)

    /**
     * Tela de confirmação do sistema esperando para ser aberta. Quem abre é a
     * Activity em primeiro plano: um `startActivity` vindo do receiver é
     * bloqueado em silêncio pelo Android (e por fabricantes como a Xiaomi)
     * sempre que o app não é considerado visível naquele instante.
     */
    val confirmacaoPendente: StateFlow<Intent?> get() = _confirmacaoPendente

    /** Chamado pelo receiver em `STATUS_PENDING_USER_ACTION`. */
    fun entregarConfirmacao(context: Context, confirmacao: Intent) {
        val semTelaObservando = _confirmacaoPendente.subscriptionCount.value == 0
        _confirmacaoPendente.value = confirmacao
        if (semTelaObservando) {
            // Processo recriado só para o broadcast: tenta direto; se o sistema
            // bloquear, a confirmação continua pendente para a próxima tela.
            try {
                context.applicationContext.startActivity(Intent(confirmacao).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
                // Segue pendente em [confirmacaoPendente].
            }
        }
    }

    /** A confirmação foi aberta pela tela, ou a sessão terminou e ela não vale mais. */
    fun confirmacaoResolvida() {
        _confirmacaoPendente.value = null
    }

    /** Abre uma sessão, copia o APK para ela e pede a confirmação do sistema. */
    @Throws(IOException::class)
    fun instalar(context: Context, arquivo: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        try {
            session.openWrite("riobus_update", 0, arquivo.length()).use { saida ->
                arquivo.inputStream().use { entrada -> entrada.copyTo(saida) }
                session.fsync(saida)
            }
            val intentStatus = Intent(context, AtualizacaoInstalarReceiver::class.java)
                .setAction(ACAO_STATUS_INSTALACAO)
            // FLAG_MUTABLE: o PackageInstaller PRECISA escrever extras (status,
            // intent de confirmação) neste PendingIntent antes de disparar o
            // broadcast — obrigatório desde a API 31, inofensivo abaixo dela.
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                sessionId,
                intentStatus,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            session.commit(pendingIntent.intentSender)
        } catch (e: Exception) {
            session.abandon()
            throw e
        } finally {
            session.close()
        }
    }
}
