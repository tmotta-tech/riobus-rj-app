package br.com.riobusrj

import android.content.Context
import br.com.riobusrj.data.repository.GtfsRepository
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.io.File
import java.time.Instant

class GtfsRepositoryCacheTest {
    @get:Rule
    val diretorio = TemporaryFolder()

    private var agoraMs = Instant.parse("2026-09-08T02:59:59Z").toEpochMilli()

    @Test
    fun `linhas perto reutiliza a celula e consulta novamente ao mudar raio ou coordenadas`() = runTest {
        val repo = repositorio()
        escrever("gtfs_rotas.tsv", "100\tCentro\n200\tBairro\n")
        val paradas = escrever("gtfs_stops.tsv", "100\t0\tCentro\t1\tP1\tCentral\t-22.9000\t-43.2000\t0\n")
        val mtime = paradas.lastModified()

        // O raio de 1 m só inclui a parada com as coordenadas exatas.
        assertEquals(listOf("100"), repo.linhasPerto(-22.9000, -43.2000, 1.0))
        paradas.writeText("200\t0\tBairro\t1\tP1\tCentral\t-22.9000\t-43.2000\t0\n")
        assertTrue(paradas.setLastModified(mtime))
        assertEquals(listOf("100"), repo.linhasPerto(-22.90001, -43.20001, 1.0))
        assertEquals(listOf("200"), repo.linhasPerto(-22.90001, -43.20001, 2.0))
        assertEquals(emptyList<String>(), repo.linhasPerto(-22.9004, -43.2000, 1.0))
    }

    @Test
    fun `frequencias reutiliza arquivo dia e linha e recalcula na virada do dia do Rio`() = runTest {
        val repo = repositorio()
        val frequencias = escrever(
            "gtfs_frequencies.tsv",
            "A100\t0\tCentro\t21600\t32400\t600\tBASE\n" +
                "A100\t0\tExtra\t36000\t43200\t900\tEXTRA\n" +
                "B200\t1\tBairro\t21600\t32400\t300\n"
        )
        escrever("gtfs_calendar.tsv", "BASE\t1\t1\t1\t1\t1\t1\t1\t20260901\t20260930\n")
        escrever("gtfs_calendar_dates.tsv", "BASE\t20260908\t2\nEXTRA\t20260908\t1\n")

        val segunda = repo.frequenciasDaRota("A100")
        assertEquals(listOf("Centro"), segunda.map { it.destino })
        assertSame(segunda, repo.frequenciasDaRota(" a100 "))
        assertEquals(listOf("Bairro"), repo.frequenciasDaRota("B200").map { it.destino })

        agoraMs += 1_000
        assertEquals(listOf("Extra"), repo.frequenciasDaRota("A100").map { it.destino })

        frequencias.writeText("A100\t0\tNovo\t36000\t43200\t900\tEXTRA\n")
        assertTrue(frequencias.setLastModified(frequencias.lastModified() + 10_000))
        assertEquals(listOf("Novo"), repo.frequenciasDaRota("A100").map { it.destino })
    }

    @Test
    fun `programacao vence na virada do ano no fuso do Rio`() = runTest {
        val repo = repositorio()
        escrever("gtfs_validade.tsv", "20261231\n")
        escrever("gtfs_calendar.tsv", "BASE\t1\t1\t1\t1\t1\t1\t1\t20260901\t20271231\n")

        agoraMs = Instant.parse("2027-01-01T02:59:59Z").toEpochMilli()
        assertEquals(null, repo.programacaoVencidaEm())
        agoraMs += 1_000
        assertEquals(20261231, repo.programacaoVencidaEm())
    }

    private fun repositorio(): GtfsRepository {
        val context = mock(Context::class.java)
        `when`(context.filesDir).thenReturn(diretorio.root)
        return GtfsRepository(context, OkHttpClient(), agoraMs = { agoraMs })
    }

    private fun escrever(nome: String, texto: String): File =
        File(diretorio.root, nome).apply { writeText(texto) }
}
