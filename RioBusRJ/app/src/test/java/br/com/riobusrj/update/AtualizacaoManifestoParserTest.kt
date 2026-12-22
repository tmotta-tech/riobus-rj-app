package br.com.riobusrj.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AtualizacaoManifestoParserTest {

    private val base = "https://riobus.example"
    private val shaValido = "a".repeat(64)

    private fun manifestoJson(
        schemaVersion: Int = 1,
        versionCode: Int = 7,
        versionName: String = "1.5.0",
        sha256: String = shaValido,
        size: Long = 12_345_678,
        minSdk: Int = 24,
        url: String = "/app/apk/$shaValido.apk",
        publishedAt: String? = "2026-01-01T00:00:00Z",
        notes: String? = "Correções de mapa"
    ): String = buildString {
        append("{")
        append("\"schemaVersion\":$schemaVersion,")
        append("\"versionCode\":$versionCode,")
        append("\"versionName\":\"$versionName\",")
        append("\"sha256\":\"$sha256\",")
        append("\"size\":$size,")
        append("\"minSdk\":$minSdk,")
        append("\"url\":\"$url\",")
        append(if (publishedAt != null) "\"publishedAt\":\"$publishedAt\"," else "\"publishedAt\":null,")
        append(if (notes != null) "\"notes\":\"$notes\"" else "\"notes\":null")
        append("}")
    }

    @Test
    fun `manifesto valido eh aceito e a url e resolvida contra a base`() {
        val manifesto = AtualizacaoManifestoParser.parse(manifestoJson(), base)
        assertNotNull(manifesto)
        assertEquals(7, manifesto!!.versionCode)
        assertEquals("1.5.0", manifesto.versionName)
        assertEquals("$base/app/apk/$shaValido.apk", manifesto.url)
        assertEquals("Correções de mapa", manifesto.notes)
    }

    @Test
    fun `schemaVersion desconhecida eh rejeitada`() {
        assertNull(AtualizacaoManifestoParser.parse(manifestoJson(schemaVersion = 2), base))
        assertNull(AtualizacaoManifestoParser.parse(manifestoJson(schemaVersion = 0), base))
    }

    @Test
    fun `sha256 invalido eh rejeitado`() {
        assertNull(AtualizacaoManifestoParser.parse(manifestoJson(sha256 = "nao-eh-hex"), base))
        assertNull(AtualizacaoManifestoParser.parse(manifestoJson(sha256 = "a".repeat(63)), base))
        assertNull(AtualizacaoManifestoParser.parse(manifestoJson(sha256 = "a".repeat(65)), base))
    }

    @Test
    fun `tamanho invalido eh rejeitado`() {
        assertNull(AtualizacaoManifestoParser.parse(manifestoJson(size = 0), base))
        assertNull(AtualizacaoManifestoParser.parse(manifestoJson(size = -1), base))
        assertNull(
            AtualizacaoManifestoParser.parse(
                manifestoJson(size = AtualizacaoManifestoParser.TAMANHO_MAXIMO_BYTES + 1),
                base
            )
        )
    }

    @Test
    fun `tamanho no limite exato eh aceito`() {
        val manifesto = AtualizacaoManifestoParser.parse(
            manifestoJson(size = AtualizacaoManifestoParser.TAMANHO_MAXIMO_BYTES),
            base
        )
        assertNotNull(manifesto)
    }

    @Test
    fun `url com outro host eh rejeitada`() {
        assertNull(
            AtualizacaoManifestoParser.parse(
                manifestoJson(url = "https://evil.example.com/app.apk"),
                base
            )
        )
    }

    @Test
    fun `url com esquema nao https eh rejeitada`() {
        assertNull(
            AtualizacaoManifestoParser.parse(
                manifestoJson(url = "http://riobus.example/app/apk/x.apk"),
                base
            )
        )
    }

    @Test
    fun `url relativa absoluta no mesmo host eh aceita`() {
        val manifesto = AtualizacaoManifestoParser.parse(
            manifestoJson(url = "https://riobus.example/app/apk/$shaValido.apk"),
            base
        )
        assertNotNull(manifesto)
    }

    @Test
    fun `versionCode nao positivo eh rejeitado`() {
        assertNull(AtualizacaoManifestoParser.parse(manifestoJson(versionCode = 0), base))
        assertNull(AtualizacaoManifestoParser.parse(manifestoJson(versionCode = -3), base))
    }

    @Test
    fun `minSdk nao positivo eh rejeitado`() {
        assertNull(AtualizacaoManifestoParser.parse(manifestoJson(minSdk = 0), base))
    }

    @Test
    fun `versionName em branco eh rejeitado`() {
        assertNull(AtualizacaoManifestoParser.parse(manifestoJson(versionName = ""), base))
    }

    @Test
    fun `json malformado eh rejeitado`() {
        assertNull(AtualizacaoManifestoParser.parse("{ nao eh json", base))
        assertNull(AtualizacaoManifestoParser.parse("", base))
    }

    @Test
    fun `notas muito longas sao cortadas`() {
        val notaLonga = "x".repeat(800)
        val manifesto = AtualizacaoManifestoParser.parse(manifestoJson(notes = notaLonga), base)
        assertEquals(500, manifesto!!.notes!!.length)
    }
}
