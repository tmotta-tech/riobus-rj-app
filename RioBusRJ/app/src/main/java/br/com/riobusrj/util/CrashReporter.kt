package br.com.riobusrj.util

import android.content.Context
import br.com.riobusrj.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Crash reporting local, sem dependência externa (Crashlytics exigiria Google
 * Services + envio de dados). Grava o stacktrace do último crash num arquivo
 * privado do app; na próxima abertura a UI pode oferecer compartilhar.
 *
 * Nenhum dado pessoal é coletado — só a pilha de exceção e infos do build.
 */
object CrashReporter {

    private fun arquivo(context: Context) = File(context.filesDir, "ultimo_crash.txt")

    fun instalar(context: Context) {
        val anterior = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, erro ->
            try {
                val sw = StringWriter()
                erro.printStackTrace(PrintWriter(sw))
                val quando = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())
                    .format(Date())
                arquivo(context).writeText(
                    buildString {
                        appendLine("RioBus RJ ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                        appendLine("Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MODEL}")
                        appendLine("Thread: ${thread.name}")
                        appendLine("Quando: $quando")
                        appendLine("----")
                        append(sw.toString())
                    }
                )
            } catch (_: Throwable) {
                // nunca deixar o próprio reporter mascarar o crash original
            }
            anterior?.uncaughtException(thread, erro)
        }
    }

    /** Relatório do último crash, se houver (a UI oferece compartilhar). */
    fun relatorioPendente(context: Context): String? {
        val f = arquivo(context)
        return if (f.exists()) f.readText().takeIf { it.isNotBlank() } else null
    }

    fun limpar(context: Context) {
        runCatching { arquivo(context).delete() }
    }
}
