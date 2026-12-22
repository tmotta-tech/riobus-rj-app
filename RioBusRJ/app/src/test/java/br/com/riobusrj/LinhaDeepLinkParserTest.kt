package br.com.riobusrj

import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.ui.LinhaDeepLinkParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinhaDeepLinkParserTest {

    @Test
    fun `abre linha municipal por esquema do app`() {
        assertEquals(
            LinhaSelecionada.Sppo("415"),
            LinhaDeepLinkParser.parse("riobusrj://linha/sppo/415")
        )
    }

    @Test
    fun `abre linha BRT por URL web`() {
        assertEquals(
            LinhaSelecionada.Brt("50"),
            LinhaDeepLinkParser.parse("https://riobus.example/linha/brt/50")
        )
    }

    @Test
    fun `rejeita fonte e codigo invalidos`() {
        assertNull(LinhaDeepLinkParser.parse("riobusrj://linha/detro/100D"))
        assertNull(LinhaDeepLinkParser.parse("riobusrj://linha/sppo/%2Fetc"))
    }

    @Test
    fun `cria links somente para linhas com identidade publica inequivoca`() {
        assertEquals(
            "riobusrj://linha/sppo/415",
            LinhaDeepLinkParser.criar(LinhaSelecionada.Sppo("415"))
        )
        assertEquals(
            "riobusrj://linha/brt/50",
            LinhaDeepLinkParser.criar(LinhaSelecionada.Brt("50"))
        )
        assertNull(LinhaDeepLinkParser.criar(LinhaSelecionada.Brt()))
        assertNull(LinhaDeepLinkParser.criar(LinhaSelecionada.Detro("100D", "NITERÓI")))
    }
}
