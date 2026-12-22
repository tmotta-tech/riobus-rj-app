package br.com.riobusrj.update

/** Que tipo de rede o WorkManager deve exigir antes de baixar o APK. */
enum class TipoRedeExigida { SOMENTE_WIFI, QUALQUER_REDE }

/**
 * Decisões puras da autoatualização: quando oferecer, quando baixar, quando
 * exigir Wi-Fi e quando um APK baixado ficou obsoleto. Nenhuma classe aqui
 * toca rede, arquivo ou Android — só compara números, o que faz cada regra
 * caber num teste JVM de uma linha.
 */
object AtualizacaoPolicy {

    /**
     * Uma atualização só é candidata quando é mais nova que a instalada e o
     * aparelho atende o `minSdk` do manifesto — nunca oferece um APK que não
     * vai nem abrir.
     */
    fun ehCandidata(
        manifesto: AtualizacaoManifesto,
        versionCodeInstalado: Int,
        sdkDispositivo: Int
    ): Boolean = manifesto.versionCode > versionCodeInstalado && manifesto.minSdk <= sdkDispositivo

    /**
     * A UI só mostra o cartão "toque para instalar" quando a MESMA versão do
     * manifesto atual já terminou de baixar e foi verificada.
     */
    fun deveOferecerInstalacao(
        manifesto: AtualizacaoManifesto,
        versionCodeInstalado: Int,
        sdkDispositivo: Int,
        versionCodeBaixado: Int?
    ): Boolean = ehCandidata(manifesto, versionCodeInstalado, sdkDispositivo) &&
        versionCodeBaixado == manifesto.versionCode

    /**
     * O worker de verificação só enfileira um download quando a versão é
     * candidata E ainda não está baixada nem em progresso — sem isso, cada
     * ciclo de 12 h reiniciaria um download que já estava correndo.
     */
    fun deveEnfileirarDownload(
        manifesto: AtualizacaoManifesto,
        versionCodeInstalado: Int,
        sdkDispositivo: Int,
        versionCodeJaBaixado: Int?,
        downloadEmAndamento: Boolean
    ): Boolean {
        if (!ehCandidata(manifesto, versionCodeInstalado, sdkDispositivo)) return false
        if (versionCodeJaBaixado == manifesto.versionCode) return false
        if (downloadEmAndamento) return false
        return true
    }

    /**
     * Um APK baixado fica obsoleto assim que a versão instalada o alcança —
     * seja porque o usuário instalou, seja porque outra via (ex.: reinstalação
     * manual) já trouxe uma versão igual ou mais nova. `app start` varre e
     * apaga: nunca ficam dois APKs no armazenamento privado.
     */
    fun arquivoBaixadoEstaObsoleto(versionCodeInstalado: Int, versionCodeArquivo: Int): Boolean =
        versionCodeInstalado >= versionCodeArquivo

    /**
     * A checagem local de assinatura só REPROVA quando leu os dois lados e
     * eles diferem. Certificado ilegível (o Android 9 devolve vazio para APK
     * em arquivo) não prova nada: o SHA-256 do manifesto já garantiu o
     * conteúdo e o instalador do sistema confere a assinatura de qualquer
     * forma — reprovar aqui deixava o aparelho preso num ciclo de downloads.
     */
    fun assinaturaPermiteInstalar(certificadosApk: Set<String>, certificadosInstalado: Set<String>): Boolean =
        certificadosApk.isEmpty() || certificadosInstalado.isEmpty() || certificadosApk == certificadosInstalado

    /** Download automático espera Wi-Fi; o forçado nas Opções aceita dados móveis. */
    fun redeParaDownload(forcadoPeloUsuario: Boolean): TipoRedeExigida =
        if (forcadoPeloUsuario) TipoRedeExigida.QUALQUER_REDE else TipoRedeExigida.SOMENTE_WIFI
}
