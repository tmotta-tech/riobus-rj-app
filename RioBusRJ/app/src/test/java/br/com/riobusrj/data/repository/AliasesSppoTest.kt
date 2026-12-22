package br.com.riobusrj.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Casos medidos em 05/10/2026 contra o GTFS publicado em 10/06/2026. */
class AliasesSppoTest {

    private val codigoPorRouteId = mapOf(
        "O0685AAA0A" to "LECD140",
        "O0856AAA0A" to "856",
        "O0355AAN0A" to "SN355",
        "O0100AAA0A" to "100",
        "O0101AAA0A" to "101"
    )
    private val codigosGtfs = setOf("LECD140", "856", "SN355", "100", "101")

    @Test
    fun `linha renumerada aponta para o codigo antigo do GTFS`() {
        val aliases = AliasesSppo.calcular(
            servicos = mapOf("685" to listOf("O0685AAA0A"), "LECD156" to listOf("O0856AAA0A")),
            codigoPorRouteId = codigoPorRouteId,
            codigosGtfs = codigosGtfs
        )
        assertEquals(mapOf("685" to "LECD140", "LECD156" to "856"), aliases)
    }

    @Test
    fun `servico que o GTFS conhece nao ganha apelido`() {
        val aliases = AliasesSppo.calcular(
            servicos = mapOf("SN355" to listOf("O0355AAN0A"), "100" to listOf("O0101AAA0A")),
            codigoPorRouteId = codigoPorRouteId,
            codigosGtfs = codigosGtfs
        )
        assertEquals(emptyMap<String, String>(), aliases)
    }

    @Test
    fun `servico com rotas de linhas diferentes ou desconhecidas fica sem apelido`() {
        val aliases = AliasesSppo.calcular(
            servicos = mapOf(
                "3" to listOf("O0003AAA0A"),
                "999" to listOf("O0100AAA0A", "O0101AAA0A")
            ),
            codigoPorRouteId = codigoPorRouteId,
            codigosGtfs = codigosGtfs
        )
        assertEquals(emptyMap<String, String>(), aliases)
    }

    @Test
    fun `catalogo mostra o numero novo no lugar do antigo`() {
        val indice = linkedMapOf("LECD140" to "Terminal Margaridas - Méier", "100" to "Praça XV - Estrada de Ferro")
        val resultado = AliasesSppo.aplicarNoIndice(
            indice = indice,
            aliases = mapOf("685" to "LECD140"),
            servicosObservados = setOf("685", "100")
        )
        assertEquals(mapOf("100" to "Praça XV - Estrada de Ferro", "685" to "Terminal Margaridas - Méier"), resultado)
    }

    @Test
    fun `codigo antigo fica no catalogo enquanto ainda ha onibus com ele`() {
        val indice = mapOf("LECD140" to "Terminal Margaridas - Méier")
        val resultado = AliasesSppo.aplicarNoIndice(
            indice = indice,
            aliases = mapOf("685" to "LECD140"),
            servicosObservados = setOf("685", "LECD140")
        )
        assertEquals(setOf("LECD140", "685"), resultado.keys)
    }

    @Test
    fun `resposta do Worker e validada`() {
        val raw = """{"observadoEm":1,"servicos":{"685":["O0685AAA0A","x;y"],"garagem":["O0685AAA0A"],"sv774":["O0774AAV0A"],"9":[]}}"""
        assertEquals(
            mapOf("685" to listOf("O0685AAA0A"), "SV774" to listOf("O0774AAV0A")),
            AliasesSppo.parseResposta(raw)
        )
        assertNull(AliasesSppo.parseResposta("<html>"))
        assertNull(AliasesSppo.parseResposta("""{"servicos":{}}"""))
    }
}
