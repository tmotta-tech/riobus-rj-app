package br.com.riobusrj

import br.com.riobusrj.data.model.TracadoFonte
import br.com.riobusrj.data.model.TracadoFrescor
import br.com.riobusrj.data.source.DetroTracadoParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetroTracadoParserTest {
    @Test
    fun `payload normalizado preserva ida volta e origem`() {
        val resultado = DetroTracadoParser.parse(
            raw = """
                {"schemaVersion":1,"segmentos":[
                  {"sentido":"ida","estado":"fresh","observadoEm":1700000000000,"pontos":[{"latitude":-22.90,"longitude":-43.20},{"latitude":-22.91,"longitude":-43.21}]},
                  {"sentido":"volta","estado":"stale","observadoEm":1699999999000,"pontos":[{"latitude":-22.91,"longitude":-43.21},{"latitude":-22.90,"longitude":-43.20}]}
                ]}
            """.trimIndent(),
            linha = 123456L,
            empresa = 1536,
            codigoComercial = "415T"
        )

        assertNotNull(resultado)
        assertEquals(listOf("ida", "volta"), resultado!!.segmentos.map { it.sentido })
        assertTrue(resultado.segmentos.all { it.origem.fonte == TracadoFonte.DETRO })
        assertEquals(1536, resultado.segmentos.first().origem.idEmpresa)
        assertEquals(123456L, resultado.segmentos.first().origem.idInterno)
        assertEquals(listOf(TracadoFrescor.FRESH, TracadoFrescor.STALE), resultado.segmentos.map { it.frescor })
        assertEquals(1_700_000_000_000L, resultado.segmentos.first().observadoEmMs)
    }

    @Test
    fun `geojson usa longitude latitude e descarta coordenada invalida`() {
        val resultado = DetroTracadoParser.parse(
            raw = """
                {"features":[{"properties":{"sentido":"1"},"geometry":{"type":"LineString","coordinates":[[-43.20,-22.90],[-43.21,-22.91],[10,10],[0,0],[-43.22,-22.92]]}}]}
            """.trimIndent(),
            linha = 9L,
            empresa = 1319,
            codigoComercial = "100D"
        )

        assertEquals(1, resultado!!.segmentos.size)
        assertEquals("1", resultado.segmentos.single().sentido)
        assertEquals(3, resultado.segmentos.single().pontos.size)
        assertEquals(-22.90, resultado.segmentos.single().pontos.first().latitude, 0.00001)
        assertEquals(-43.22, resultado.segmentos.single().pontos.last().longitude, 0.00001)
    }

    @Test
    fun `payload sem dois pontos validos e ignorado`() {
        val resultado = DetroTracadoParser.parse(
            raw = """{"segmentos":[{"sentido":"ida","pontos":[{"lat":-22.9,"lon":-43.2}]}]}""",
            linha = 1L,
            empresa = 1536,
            codigoComercial = "X"
        )

        assertNull(resultado)
    }

    @Test
    fun `identidade ou versao divergente do contrato e rejeitada`() {
        val segmento = """[{"sentido":"ida","pontos":[{"lat":-22.9,"lon":-43.2},{"lat":-22.8,"lon":-43.1}]}]"""

        assertNull(DetroTracadoParser.parse(
            """{"schemaVersion":2,"empresa":1536,"linha":9,"segmentos":$segmento}""",
            9L, 1536, "100D"
        ))
        assertNull(DetroTracadoParser.parse(
            """{"schemaVersion":1,"empresa":1319,"linha":9,"segmentos":$segmento}""",
            9L, 1536, "100D"
        ))
        assertNull(DetroTracadoParser.parse(
            """{"schemaVersion":1,"fonte":"SPPO","empresa":1536,"linha":9,"segmentos":$segmento}""",
            9L, 1536, "100D"
        ))
    }
}
