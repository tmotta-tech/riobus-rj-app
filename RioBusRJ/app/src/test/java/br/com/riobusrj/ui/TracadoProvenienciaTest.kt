package br.com.riobusrj.ui

import br.com.riobusrj.data.model.TracadoProveniencia
import br.com.riobusrj.data.model.TracadoFonte
import br.com.riobusrj.data.source.DetroTracadoParser
import org.junit.Assert.assertEquals
import org.junit.Test

class TracadoProvenienciaTest {
    @Test
    fun `payload DETRO permanece oficial`() {
        val resultado = DetroTracadoParser.parse(
            raw = """
                {"schemaVersion":1,"fonte":"DETRO","empresa":1536,"linha":123,
                 "segmentos":[{"sentido":"ida","pontos":[
                   {"latitude":-22.90,"longitude":-43.20},
                   {"latitude":-22.91,"longitude":-43.21}]}]}
            """.trimIndent(),
            linha = 123L,
            empresa = 1536,
            codigoComercial = "415T"
        )

        assertEquals(TracadoProveniencia.DETRO_OFICIAL, resultado!!.proveniencia)
        assertEquals(TracadoProveniencia.DETRO_OFICIAL, resultado.segmentos.single().proveniencia)
        assertEquals(TracadoFonte.DETRO, resultado.segmentos.single().origem.fonte)
    }

    @Test
    fun `payload reconstruido marca rota aproximada`() {
        val resultado = DetroTracadoParser.parse(
            raw = """
                {"schemaVersion":1,"fonte":"DETRO_RECONSTRUIDO","aproximado":true,
                 "empresa":1536,"linha":123,"segmentos":[{"sentido":"ida","pontos":[
                   {"latitude":-22.90,"longitude":-43.20},
                   {"latitude":-22.91,"longitude":-43.21}]}]}
            """.trimIndent(),
            linha = 123L,
            empresa = 1536,
            codigoComercial = "415T"
        )

        assertEquals(TracadoProveniencia.RECONSTRUIDO_APROXIMADO, resultado!!.proveniencia)
        assertEquals(
            TracadoProveniencia.RECONSTRUIDO_APROXIMADO,
            resultado.segmentos.single().proveniencia
        )
    }

    @Test
    fun `estilo visual separa oficial de aproximado`() {
        assertEquals(
            EstiloVisualTracado.SOLIDO,
            TracadoProveniencia.DETRO_OFICIAL.estiloVisual()
        )
        assertEquals(
            EstiloVisualTracado.TRACEJADO,
            TracadoProveniencia.RECONSTRUIDO_APROXIMADO.estiloVisual()
        )
    }
}
