package br.com.riobusrj.ui

internal class AlertaChegadaFila(
    private val capacidade: Int = CAPACIDADE_PADRAO
) {
    private val itens = ArrayDeque<MensagemUi.OnibusChegando>()

    fun adicionar(novos: List<MensagemUi.OnibusChegando>) {
        for (novo in novos) {
            // O mesmo alerta ainda pendente não precisa aparecer duas vezes seguidas.
            if (novo.alertaId.isNotEmpty() && itens.any { it.alertaId == novo.alertaId }) continue
            itens.addLast(novo)
        }
        // Mantém o aviso em exibição (primeiro) e descarta os pendentes mais antigos.
        while (itens.size > capacidade && itens.size > 1) itens.removeAt(1)
    }

    /** Descarta avisos pendentes de alertas que o usuário já desligou. */
    fun reter(alertasAtivos: Set<String>) {
        itens.removeAll { it.alertaId.isNotEmpty() && it.alertaId !in alertasAtivos }
    }

    fun atual(): MensagemUi.OnibusChegando? = itens.firstOrNull()

    fun consumir(): MensagemUi.OnibusChegando? = itens.removeFirstOrNull()

    private companion object {
        const val CAPACIDADE_PADRAO = 5
    }
}
