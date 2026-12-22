package br.com.riobusrj.data.local

import android.content.Context
import br.com.riobusrj.ui.CABECALHO_CSV_PREVISAO
import br.com.riobusrj.ui.RegistroPrevisao
import br.com.riobusrj.ui.paraCsv
import br.com.riobusrj.ui.registroPrevisaoDoCsv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Previsões conferidas com a chegada real ([RegistroPrevisao]), num CSV local.
 * Só fica no aparelho; sai dele quando o usuário compartilha pelas
 * Configurações. Guarda as [MAX_REGISTROS] mais recentes.
 */
internal class PrecisaoPrevisaoStore(context: Context) {

    private val arquivo = File(context.filesDir, "precisao_previsao.csv")
    private val trava = Mutex()

    suspend fun adicionar(registros: List<RegistroPrevisao>) {
        if (registros.isEmpty()) return
        withContext(Dispatchers.IO) {
            trava.withLock {
                arquivo.appendText(registros.joinToString("") { it.paraCsv() + "\n" })
                val linhas = arquivo.readLines()
                if (linhas.size > MAX_REGISTROS + FOLGA_CORTE) {
                    arquivo.writeText(linhas.takeLast(MAX_REGISTROS).joinToString("") { "$it\n" })
                }
            }
        }
    }

    suspend fun todos(): List<RegistroPrevisao> = withContext(Dispatchers.IO) {
        trava.withLock {
            if (!arquivo.isFile) emptyList() else arquivo.readLines().mapNotNull(::registroPrevisaoDoCsv)
        }
    }

    /** CSV com cabeçalho das [limite] mais recentes — o compartilhamento tem limite de tamanho. */
    suspend fun csv(limite: Int = LIMITE_COMPARTILHAMENTO): String =
        (listOf(CABECALHO_CSV_PREVISAO) + todos().takeLast(limite).map { it.paraCsv() }).joinToString("\n")

    suspend fun limpar() {
        withContext(Dispatchers.IO) { trava.withLock { arquivo.delete() } }
    }

    private companion object {
        const val MAX_REGISTROS = 3_000
        const val FOLGA_CORTE = 500
        const val LIMITE_COMPARTILHAMENTO = 1_000
    }
}
