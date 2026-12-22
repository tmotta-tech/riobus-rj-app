package br.com.riobusrj

import br.com.riobusrj.data.model.AppConfigRemota
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.FuncoesRemotas
import br.com.riobusrj.data.source.AppConfigParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class AppConfigParserTest {

    @Test
    fun `interpreta configuracao versionada e limita valores operacionais`() {
        val config = AppConfigParser.parse("""
            {
              "schemaVersion": 1,
              "recommendedPollingSeconds": 5,
              "gtfsMaxAgeDays": 500,
              "sources": { "sppo": true, "brt": false, "detro": true },
              "message": "  Manutenção programada  ",
              "campoFuturo": true
            }
        """.trimIndent())!!

        assertEquals(15, config.intervaloMinimoSegundos)
        assertEquals(90L, config.gtfsMaxAgeDias)
        assertEquals(setOf(Fonte.SPPO, Fonte.DETRO), config.fontesHabilitadas)
        assertEquals("Manutenção programada", config.mensagem)
    }

    @Test
    fun `le versao minima e chaves de funcao, ligadas quando faltam`() {
        val completa = AppConfigParser.parse(
            """{"schemaVersion":1,"minVersionCode":25,"features":{"projecaoTracado":false}}"""
        )!!
        assertEquals(25, completa.versaoMinima)
        assertFalse(completa.funcoes.projecaoTracado)

        val antiga = AppConfigParser.parse("""{"schemaVersion":1}""")!!
        assertEquals(0, antiga.versaoMinima)
        assertTrue(antiga.funcoes.projecaoTracado)
        assertEquals(0, AppConfigParser.parse("""{"schemaVersion":1,"minVersionCode":-3}""")!!.versaoMinima)
    }

    @Test
    fun `guardada volta igual, sem a mensagem`() {
        val config = AppConfigRemota(
            intervaloMinimoSegundos = 30,
            gtfsMaxAgeDias = 14,
            fontesHabilitadas = setOf(Fonte.SPPO, Fonte.BRT),
            mensagem = "aviso de hoje",
            versaoMinima = 24,
            funcoes = FuncoesRemotas(projecaoTracado = false)
        )
        assertEquals(config.copy(mensagem = null), AppConfigParser.parse(AppConfigParser.paraJson(config)))
    }

    @Test
    fun `rejeita schema desconhecido e JSON malformado`() {
        assertNull(AppConfigParser.parse("""{"schemaVersion":2}"""))
        assertNull(AppConfigParser.parse("não é JSON"))
    }
}
