package br.com.riobusrj.update

/**
 * Estado observável da autoatualização, do ponto de vista da UI. `Pronta` é a
 * única variante persistida (sobrevive a reinício do processo); as demais vêm
 * de observar o [androidx.work.WorkInfo] do download em curso.
 */
sealed interface AtualizacaoEstado {
    /** Nada em progresso e nenhuma atualização verificada baixada. */
    data object Ocioso : AtualizacaoEstado

    /** Download agendado no WorkManager, aguardando Wi-Fi não-medido para iniciar. */
    data class AguardandoRede(val versionCode: Int) : AtualizacaoEstado

    data class Baixando(val versionCode: Int, val progresso: Int) : AtualizacaoEstado

    /** APK verificado (hash + assinatura + versionCode) e pronto para instalar. */
    data class Pronta(
        val versionCode: Int,
        val versionName: String,
        val caminhoArquivo: String,
        val tamanhoBytes: Long,
        val notas: String?
    ) : AtualizacaoEstado

    /** Mensagem já sanitizada — nunca stacktrace ou caminho de arquivo cru. */
    data class Erro(val mensagemSanitizada: String) : AtualizacaoEstado
}
