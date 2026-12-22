package br.com.riobusrj.ui

import br.com.riobusrj.data.model.LinhaDetro
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.OrigemTracado
import br.com.riobusrj.data.model.PontoGeografico
import br.com.riobusrj.data.model.RotaDetroId
import br.com.riobusrj.data.model.SegmentoTracado
import br.com.riobusrj.data.model.TracadoFonte
import br.com.riobusrj.data.model.TracadoLinha
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TracadoDetroPolicyTest {
    private val detro = LinhaSelecionada.Detro(
        codigo = "415T",
        nome = "Caxias - Barra",
        rotaId = RotaDetroId.normalizar("Caxias - Barra")
    )

    @Test
    fun `fontes mistas e ate tres linhas incluem DETRO`() {
        val linhas = listOf(detro, LinhaSelecionada.Sppo("100"), LinhaSelecionada.Brt("50"))

        assertEquals(listOf(detro), linhasDetroParaDesenhar(linhas, null, habilitado = true))
        assertEquals(linhas.filter { it !is LinhaSelecionada.Detro }, linhasParaDesenhar(linhas, null, true))
    }

    @Test
    fun `acima de tres linhas somente filtro DETRO seleciona sua geometria`() {
        val linhas = listOf(
            LinhaSelecionada.Sppo("100"),
            LinhaSelecionada.Sppo("101"),
            LinhaSelecionada.Sppo("102"),
            detro
        )

        assertTrue(linhasDetroParaDesenhar(linhas, null, true).isEmpty())
        assertEquals(listOf(detro), linhasDetroParaDesenhar(linhas, detro.chaveId, true))
    }

    @Test
    fun `toggle desligado remove DETRO e filtros antigos`() {
        val atual = mapOf(
            detro.chaveId to listOf(segmento(1536, 10L, "ida")),
            "S:100" to listOf(segmento(null, null, "gtfs"))
        )

        assertTrue(linhasDetroParaDesenhar(listOf(detro), null, false).isEmpty())
        assertTrue(reterTracadosDetroSolicitados(atual, emptyList()).isEmpty())
    }

    @Test
    fun `duas empresas e ids internos preservam origem e deduplicam trecho`() {
        val catalogo = listOf(
            LinhaDetro(10L, 1319, "415T", "415T Caxias - Barra", ""),
            LinhaDetro(11L, 1536, "415T", "415T Caxias - Barra", "")
        )
        val entradas = catalogo.map { linha ->
            TracadoLinha(
                linha.idEmpresa,
                linha.idInterno,
                linha.codigoComercial,
                listOf(segmento(linha.idEmpresa, linha.idInterno, "ida"))
            )
        }
        val resultado = agruparTracadosDetro(entradas, listOf(detro), catalogo)
        val segmentos = resultado.getValue(detro.chaveId)

        assertEquals(2, segmentos.size)
        assertEquals(setOf(1319, 1536), segmentos.map { it.origem.idEmpresa }.toSet())
        assertEquals(setOf(10L, 11L), segmentos.map { it.origem.idInterno }.toSet())
    }

    private fun segmento(empresa: Int?, id: Long?, sentido: String) = SegmentoTracado(
        origem = OrigemTracado(TracadoFonte.DETRO, empresa, id),
        sentido = sentido,
        pontos = listOf(PontoGeografico(-22.9, -43.2), PontoGeografico(-22.91, -43.21))
    )
}
