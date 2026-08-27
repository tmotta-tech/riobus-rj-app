package br.com.riobusrj

import br.com.riobusrj.data.source.GtfsArchiveParser
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Integração opcional com o feed real. Execute definindo
 * RIOBUS_GTFS_TEST_ZIP para um ZIP oficial já baixado.
 */
class GtfsOfficialFeedTest {
    @Test
    fun `feed oficial produz catalogo tracados paradas e frequencias`() {
        val caminho = System.getenv("RIOBUS_GTFS_TEST_ZIP").orEmpty()
        assumeTrue("RIOBUS_GTFS_TEST_ZIP não definido", caminho.isNotBlank())
        val arquivo = File(caminho)
        assumeTrue("ZIP oficial não encontrado", arquivo.isFile)

        val resultado = GtfsArchiveParser.parse(arquivo)

        assertTrue("catálogo de rotas vazio", resultado.indice.size >= 50)
        assertTrue("traçados vazios", resultado.tracados.size >= 50)
        assertTrue("paradas por linha vazias", resultado.paradas.size >= 10)
        assertTrue("frequências por linha vazias", resultado.frequencias.size >= 10)
    }
}
