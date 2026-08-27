package br.com.riobusrj

import br.com.riobusrj.data.source.GtfsRoutesParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GtfsRoutesParserTest {

    private val routesTxt = """
        route_id,agency_id,route_short_name,route_long_name,route_type,route_color
        O0100AAA0A,22005,100,"Central, Circular (Rodoviária)",3,FFFFFF
        O0022AAA0A,22101,22,Jardim Oceânico x Alvorada (Parador),3,0000FF
        SEMSHORT,22005,,Sem código,3,FFFFFF
    """.trimIndent()

    @Test
    fun `parse com aspas e virgula interna, colunas por cabecalho`() {
        val rotas = GtfsRoutesParser.parse(routesTxt)
        assertEquals(2, rotas.size) // linha sem short_name descartada
        assertEquals("100", rotas[0].shortName)
        assertEquals("Central, Circular (Rodoviária)", rotas[0].longName)
    }

    @Test
    fun `indice por codigo em uppercase`() {
        val idx = GtfsRoutesParser.indicePorCodigo(GtfsRoutesParser.parse(routesTxt))
        assertEquals("Jardim Oceânico x Alvorada (Parador)", idx["22"])
    }

    @Test
    fun `ordem de colunas diferente continua funcionando`() {
        val alt = "route_long_name,route_id,route_short_name\nDestino X,ID1,417T"
        val rotas = GtfsRoutesParser.parse(alt)
        assertEquals(1, rotas.size)
        assertEquals("417T", rotas[0].shortName)
        assertEquals("Destino X", rotas[0].longName)
    }

    @Test
    fun `BOM utf-8 e CRLF nao quebram o cabecalho`() {
        val comBom = "﻿route_id,route_short_name,route_long_name\r\nID1,100,Central\r\n"
        assertEquals(1, GtfsRoutesParser.parse(comBom).size)
    }

    @Test
    fun `arquivo sem colunas esperadas devolve vazio`() {
        assertTrue(GtfsRoutesParser.parse("foo,bar\n1,2").isEmpty())
        assertTrue(GtfsRoutesParser.parse("").isEmpty())
    }

    @Test
    fun `aspas escapadas dentro do campo`() {
        val campos = GtfsRoutesParser.splitCsv("a,\"diz \"\"oi\"\", tchau\",c")
        assertEquals(listOf("a", "diz \"oi\", tchau", "c"), campos)
    }
}
