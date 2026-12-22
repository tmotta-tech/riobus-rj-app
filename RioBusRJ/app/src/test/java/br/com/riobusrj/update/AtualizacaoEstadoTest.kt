package br.com.riobusrj.update

import androidx.work.Data
import androidx.work.WorkInfo
import androidx.work.workDataOf
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

class AtualizacaoEstadoTest {

    private fun workInfo(
        state: WorkInfo.State,
        progress: Data = Data.EMPTY,
        output: Data = Data.EMPTY
    ): WorkInfo = WorkInfo(
        id = UUID.randomUUID(),
        state = state,
        tags = emptySet(),
        outputData = output,
        progress = progress,
        runAttemptCount = 0,
        generation = 0
    )

    @Test
    fun `trabalho ENQUEUED vira AguardandoRede em vez de Baixando 0 por cento`() {
        val estado = derivarEstadoDownload(listOf(workInfo(WorkInfo.State.ENQUEUED)))
        assertEquals(AtualizacaoEstado.AguardandoRede(0), estado)
    }

    @Test
    fun `trabalho RUNNING vira Baixando com progresso real`() {
        val estado = derivarEstadoDownload(
            listOf(
                workInfo(
                    WorkInfo.State.RUNNING,
                    progress = workDataOf(
                        AtualizacaoDownloadWorker.CHAVE_PROGRESSO to 42,
                        AtualizacaoDownloadWorker.CHAVE_VERSION_CODE_PROGRESSO to 29
                    )
                )
            )
        )
        assertEquals(AtualizacaoEstado.Baixando(29, 42), estado)
    }

    @Test
    fun `trabalho FAILED vira Erro com mensagem sanitizada`() {
        val estado = derivarEstadoDownload(
            listOf(
                workInfo(
                    WorkInfo.State.FAILED,
                    output = workDataOf(AtualizacaoDownloadWorker.CHAVE_ERRO to "Falha de rede")
                )
            )
        )
        assertEquals(AtualizacaoEstado.Erro("Falha de rede"), estado)
    }
}
