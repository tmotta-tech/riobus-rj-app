package br.com.riobusrj

import br.com.riobusrj.data.model.LinhaDetro
import br.com.riobusrj.data.source.DetroNormalizador
import org.junit.Assert.assertEquals
import org.junit.Test

/** Entradas REAIS dos catálogos das empresas 1319 e 1536 (15/07/2026). */
class DetroNormalizadorTest {

    private fun l(id: Long, desc: String, emp: Int = 1536) = LinhaDetro(
        idInterno = id, idEmpresa = emp,
        codigoComercial = desc.substringBefore(' '),
        descricao = desc, cnpjOperadora = ""
    )

    private val catalogo1536 = listOf(
        l(161010000, "415T DUQUE DE CAXIAS - BARRA DA TIJUCA SAC"),
        l(161010001, "415T-A MAGE - DUQUE DE CAXIAS (ALIMENTADOR) SAC"),
        l(161010002, "416T DUQUE DE CAXIAS - BARRA DA TIJUCA (RAPIDO)SAC"),
        l(161010003, "2415T DUQUE DE CAXIAS - BARRA DA TIJUCA AC"),
        l(161010004, "417T XEREM - BARRA DA TIJUCA SAC"),
        l(161010005, "XEREM - BARRA DA TIJUCA AC")
    )

    @Test
    fun `codigos comerciais do catalogo permanecem pesquisaveis`() {
        val norm = DetroNormalizador.normalizar(catalogo1536)
        val codigos = norm.associate { it.idInterno to it.codigoComercial }
        assertEquals("415T", codigos[161010000])
        assertEquals("415T-A", codigos[161010001])
        assertEquals("2415T", codigos[161010003])
        assertEquals("416T", codigos[161010002])
    }

    @Test
    fun `entrada sem codigo herda 417T pelo nome da rota`() {
        val norm = DetroNormalizador.normalizar(catalogo1536)
        assertEquals("417T", norm.first { it.idInterno == 161010005L }.codigoComercial)
    }

    @Test
    fun `nome exibido remove somente o codigo real e sua pontuacao`() {
        val linha = LinhaDetro(
            idInterno = 1,
            idEmpresa = 1536,
            codigoComercial = "417T",
            descricao = "417T. XEREM - BARRA DA TIJUCA SAC",
            cnpjOperadora = ""
        )

        assertEquals(
            "XEREM - BARRA DA TIJUCA SAC",
            DetroNormalizador.nomeExibicao(linha)
        )
    }

    @Test
    fun `linhas com origens e destinos distintos nao sao agrupadas`() {
        val cat = listOf(
            l(185009000, "100D NITEROI - CANDELARIA SA", 1319),
            l(185009002, "2100D NITEROI - CASTELO AC", 1319),
            l(185001000, "425D ALCANTARA - CAMPO GRANDE (VILA MILITAR) SA", 1319),
            l(185001002, "2425D ALCANTARA - CAMPO GRANDE (VILA MILITAR) AC", 1319),
            l(185001003, "4425D BARRETO - CAMPO GRANDE (VIA VILA MILITAR) AC", 1319),
            l(185006000, "533D ALCANTARA - MEIER (VIA PPCS) SA", 1319),
            l(185006003, "ALCANTARA - MEIER (VIA SAO CRISTOVAO) SAC", 1319),
            l(185003001, "423M NITEROI - PORTAO DO ROSA (VIA BR-101) SA", 1319)
        )
        val norm = DetroNormalizador.normalizar(cat)
        val codigos = norm.associate { it.idInterno to it.codigoComercial }
        assertEquals("2100D", codigos[185009002])
        assertEquals("2425D", codigos[185001002])
        assertEquals("4425D", codigos[185001003])
        // via diferente (SAO CRISTOVAO vs PPCS) NÃO herda o 533D
        assertEquals(
            "ALCANTARA - MEIER (VIA SAO CRISTOVAO)",
            codigos[185006003]
        )
        // 423M tem 4 caracteres mas "23M" não existe → intocada
        assertEquals("423M", codigos[185003001])
    }

    @Test
    fun `codigos com prefixo de letras e vans permanecem distintos`() {
        val cat = listOf(
            l(1, "P530 PETROPOLIS - POSSE SA", 1400),
            l(100, "VAN 100 - CONQUISTA X TERESOPOLIS", 1289),
            l(101, "VAN 101 - CORDEIRO X NOVA FRIBURGO", 1289)
        )

        val codigos = DetroNormalizador.normalizar(cat).map { it.codigoComercial }

        assertEquals(listOf("P530", "VAN 100", "VAN 101"), codigos)
    }

    @Test
    fun `rota sem codigo usa o nome completo e nao agrupa pela primeira cidade`() {
        val cat = listOf(
            l(1, "RIO DAS OSTRAS - RIO DE JANEIRO A", 1400),
            l(2, "RIO BONITO - NITEROI SA", 1400)
        )

        val codigos = DetroNormalizador.normalizar(cat).map { it.codigoComercial }

        assertEquals(
            listOf("RIO DAS OSTRAS - RIO DE JANEIRO", "RIO BONITO - NITEROI"),
            codigos
        )
    }

    @Test
    fun `mesma rota 415T de duas operadoras forma um unico grupo`() {
        val cat = listOf(
            l(205003000, "415T DUQUE DE CAXIAS - BARRA DA TIJUCA SAC", 1532),
            l(161010000, "415T DUQUE DE CAXIAS - BARRA DA TIJUCA SAC", 1536)
        )

        val grupos = DetroNormalizador.agruparPorRota(DetroNormalizador.normalizar(cat))

        assertEquals(1, grupos.size)
        assertEquals(setOf(1532, 1536), grupos.single().linhas.map { it.idEmpresa }.toSet())
    }

    @Test
    fun `codigo P135 usado por rotas diferentes forma dois grupos`() {
        val cat = listOf(
            l(1, "P135 BARRA DO PIRAI - BARRA MANSA (V. REDONDA) SA", 1533),
            l(2, "P135 RESENDE - ITATIAIA SA", 1473)
        )

        val grupos = DetroNormalizador.agruparPorRota(DetroNormalizador.normalizar(cat))

        assertEquals(2, grupos.size)
        assertEquals(setOf("P135"), grupos.map { it.codigoComercial }.toSet())
    }

    @Test
    fun `origem e destino invertidos continuam sendo a mesma rota`() {
        val cat = listOf(
            l(1, "425T BARRA DA TIJUCA - QUEIMADOS SAC", 1525),
            l(2, "425T QUEIMADOS - BARRA DA TIJUCA SAC", 1807)
        )

        assertEquals(1, DetroNormalizador.agruparPorRota(cat).size)
    }
}
