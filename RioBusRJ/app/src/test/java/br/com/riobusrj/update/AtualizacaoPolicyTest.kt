package br.com.riobusrj.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AtualizacaoPolicyTest {

    private fun manifesto(versionCode: Int = 7, minSdk: Int = 24) = AtualizacaoManifesto(
        versionCode = versionCode,
        versionName = "1.5.0",
        sha256 = "a".repeat(64),
        size = 10_000_000,
        minSdk = minSdk,
        url = "https://worker.example/app/apk/x.apk",
        publishedAt = null,
        notes = null
    )

    // ---- ehCandidata ----

    @Test
    fun `versao mais nova e compativel eh candidata`() {
        assertTrue(AtualizacaoPolicy.ehCandidata(manifesto(versionCode = 7), versionCodeInstalado = 6, sdkDispositivo = 30))
    }

    @Test
    fun `versao igual ou mais antiga nao eh candidata`() {
        assertFalse(AtualizacaoPolicy.ehCandidata(manifesto(versionCode = 6), versionCodeInstalado = 6, sdkDispositivo = 30))
        assertFalse(AtualizacaoPolicy.ehCandidata(manifesto(versionCode = 5), versionCodeInstalado = 6, sdkDispositivo = 30))
    }

    @Test
    fun `minSdk maior que o do aparelho nao eh candidata`() {
        assertFalse(
            AtualizacaoPolicy.ehCandidata(manifesto(versionCode = 7, minSdk = 31), versionCodeInstalado = 6, sdkDispositivo = 30)
        )
    }

    // ---- deveOferecerInstalacao ----

    @Test
    fun `oferece instalacao so quando a versao baixada bate com o manifesto atual`() {
        val m = manifesto(versionCode = 7)
        assertTrue(AtualizacaoPolicy.deveOferecerInstalacao(m, versionCodeInstalado = 6, sdkDispositivo = 30, versionCodeBaixado = 7))
        assertFalse(AtualizacaoPolicy.deveOferecerInstalacao(m, versionCodeInstalado = 6, sdkDispositivo = 30, versionCodeBaixado = 6))
        assertFalse(AtualizacaoPolicy.deveOferecerInstalacao(m, versionCodeInstalado = 6, sdkDispositivo = 30, versionCodeBaixado = null))
    }

    @Test
    fun `nao oferece instalacao se nao for mais candidata mesmo com arquivo baixado`() {
        val m = manifesto(versionCode = 6)
        assertFalse(AtualizacaoPolicy.deveOferecerInstalacao(m, versionCodeInstalado = 6, sdkDispositivo = 30, versionCodeBaixado = 6))
    }

    // ---- deveEnfileirarDownload ----

    @Test
    fun `enfileira download quando candidata sem baixar e sem download em curso`() {
        val m = manifesto(versionCode = 7)
        assertTrue(
            AtualizacaoPolicy.deveEnfileirarDownload(
                m, versionCodeInstalado = 6, sdkDispositivo = 30,
                versionCodeJaBaixado = null, downloadEmAndamento = false
            )
        )
    }

    @Test
    fun `nao enfileira de novo quando a mesma versao ja foi baixada`() {
        val m = manifesto(versionCode = 7)
        assertFalse(
            AtualizacaoPolicy.deveEnfileirarDownload(
                m, versionCodeInstalado = 6, sdkDispositivo = 30,
                versionCodeJaBaixado = 7, downloadEmAndamento = false
            )
        )
    }

    @Test
    fun `nao enfileira quando ja ha download em andamento`() {
        val m = manifesto(versionCode = 7)
        assertFalse(
            AtualizacaoPolicy.deveEnfileirarDownload(
                m, versionCodeInstalado = 6, sdkDispositivo = 30,
                versionCodeJaBaixado = null, downloadEmAndamento = true
            )
        )
    }

    @Test
    fun `nao enfileira quando nao e candidata`() {
        val m = manifesto(versionCode = 6)
        assertFalse(
            AtualizacaoPolicy.deveEnfileirarDownload(
                m, versionCodeInstalado = 6, sdkDispositivo = 30,
                versionCodeJaBaixado = null, downloadEmAndamento = false
            )
        )
    }

    // ---- arquivoBaixadoEstaObsoleto ----

    @Test
    fun `arquivo fica obsoleto quando a instalada alcanca ou passa a versao baixada`() {
        assertTrue(AtualizacaoPolicy.arquivoBaixadoEstaObsoleto(versionCodeInstalado = 7, versionCodeArquivo = 7))
        assertTrue(AtualizacaoPolicy.arquivoBaixadoEstaObsoleto(versionCodeInstalado = 8, versionCodeArquivo = 7))
        assertFalse(AtualizacaoPolicy.arquivoBaixadoEstaObsoleto(versionCodeInstalado = 6, versionCodeArquivo = 7))
    }

    // ---- assinaturaPermiteInstalar ----

    @Test
    fun `assinatura igual permite e diferente reprova`() {
        assertTrue(AtualizacaoPolicy.assinaturaPermiteInstalar(setOf("aa"), setOf("aa")))
        assertFalse(AtualizacaoPolicy.assinaturaPermiteInstalar(setOf("aa"), setOf("bb")))
    }

    @Test
    fun `certificado ilegivel nao bloqueia a instalacao`() {
        // Android 9 devolve vazio para o APK em arquivo; o instalador do sistema decide.
        assertTrue(AtualizacaoPolicy.assinaturaPermiteInstalar(emptySet(), setOf("aa")))
        assertTrue(AtualizacaoPolicy.assinaturaPermiteInstalar(setOf("aa"), emptySet()))
    }

    // ---- redeParaDownload ----

    @Test
    fun `rede automatica exige wifi e forcada aceita qualquer rede`() {
        assertEquals(TipoRedeExigida.SOMENTE_WIFI, AtualizacaoPolicy.redeParaDownload(forcadoPeloUsuario = false))
        assertEquals(TipoRedeExigida.QUALQUER_REDE, AtualizacaoPolicy.redeParaDownload(forcadoPeloUsuario = true))
    }
}
