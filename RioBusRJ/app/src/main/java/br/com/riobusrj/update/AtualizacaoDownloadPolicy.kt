package br.com.riobusrj.update

/**
 * Regras puras do fluxo de download: por onde retomar um arquivo parcial e
 * quando abortar por exceder o tamanho declarado no manifesto. Isolado do
 * OkHttp/File para poder ser testado sem tocar disco ou rede.
 */
object AtualizacaoDownloadPolicy {

    /** Onde retomar: o offset a pedir por `Range` e se o arquivo parcial deve ser descartado antes. */
    data class DecisaoResumo(val offsetBytes: Long, val descartarParcial: Boolean)

    /**
     * Um parcial vazio ou negativo não tem o que retomar. Um parcial igual ou
     * maior que o tamanho declarado não é confiável — o manifesto pode ter
     * mudado de versão sem o arquivo antigo ter sido limpo — então descarta e
     * recomeça do zero em vez de arriscar publicar um APK truncado ou de outra
     * versão como "pronto".
     */
    fun decidirResumo(tamanhoParcial: Long, tamanhoDeclarado: Long): DecisaoResumo = when {
        tamanhoParcial <= 0L -> DecisaoResumo(0L, descartarParcial = false)
        tamanhoParcial >= tamanhoDeclarado -> DecisaoResumo(0L, descartarParcial = true)
        else -> DecisaoResumo(tamanhoParcial, descartarParcial = false)
    }

    /**
     * Servidor mentiroso ou resposta corrompida: se o total já escrito passar
     * do tamanho do manifesto, aborta imediatamente em vez de continuar
     * gravando um arquivo que nunca vai bater com o SHA-256 esperado.
     */
    fun excedeuTamanhoDeclarado(bytesEscritosTotal: Long, tamanhoDeclarado: Long): Boolean =
        bytesEscritosTotal > tamanhoDeclarado

    /** Progresso 0–100 para `setProgress`; nunca negativo nem acima de 100 por um total incoerente. */
    fun progressoPercentual(bytesEscritosTotal: Long, tamanhoDeclarado: Long): Int {
        if (tamanhoDeclarado <= 0L) return 0
        val bruto = (bytesEscritosTotal * 100 / tamanhoDeclarado)
        return bruto.coerceIn(0L, 100L).toInt()
    }
}
