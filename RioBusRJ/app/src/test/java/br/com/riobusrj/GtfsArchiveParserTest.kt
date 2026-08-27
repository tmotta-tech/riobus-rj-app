package br.com.riobusrj

import br.com.riobusrj.data.repository.GtfsRepository
import br.com.riobusrj.data.source.GtfsArchiveParser
import br.com.riobusrj.data.source.GtfsLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.OutputStreamWriter
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class GtfsArchiveParserTest {

    @Test
    fun `rejects negative limits at construction`() {
        listOf(
            { GtfsLimits(maxZipEntries = -1) },
            { GtfsLimits(maxRoutesRows = -1) },
            { GtfsLimits(maxTripsRows = -1) },
            { GtfsLimits(maxShapesRows = -1) },
            { GtfsLimits(maxStopsRows = -1) },
            { GtfsLimits(maxStopTimesRows = -1) },
            { GtfsLimits(maxFrequenciesRows = -1) },
            { GtfsLimits(maxFieldChars = -1) },
            { GtfsLimits(maxUniqueShapeIds = -1) },
            { GtfsLimits(maxRouteShapeRelations = -1) },
            { GtfsLimits(maxRoutesBytes = -1) },
            { GtfsLimits(maxTripsBytes = -1) },
            { GtfsLimits(maxShapesBytes = -1) },
            { GtfsLimits(maxStopsBytes = -1) },
            { GtfsLimits(maxStopTimesBytes = -1) },
            { GtfsLimits(maxFrequenciesBytes = -1) },
            { GtfsLimits(maxLineChars = -1) }
        ).forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) { invalid() }
        }
    }

    @Test
    fun `accepts zero limits as valid budgets`() {
        GtfsLimits(
            maxZipEntries = 0,
            maxRoutesRows = 0,
            maxTripsRows = 0,
            maxShapesRows = 0,
            maxFieldChars = 0,
            maxUniqueShapeIds = 0,
            maxRouteShapeRelations = 0
        )
    }

    @Test
    fun `accepts zip entry count at budget and rejects one above`() {
        assertParses(gtfsZip(), GtfsLimits(maxZipEntries = 3))
        assertRejected(gtfsZip(extraEntries = 1), GtfsLimits(maxZipEntries = 3))
    }

    @Test
    fun `routes row budget accepts exact count and rejects one above`() {
        assertParses(gtfsZip(routes = routes(2)), GtfsLimits(maxRoutesRows = 2))
        assertRejected(gtfsZip(routes = routes(3)), GtfsLimits(maxRoutesRows = 2))
    }

    @Test
    fun `trips row budget accepts exact count and rejects one above`() {
        assertParses(gtfsZip(trips = trips("S1", "S1")), GtfsLimits(maxTripsRows = 2))
        assertRejected(gtfsZip(trips = trips("S1", "S1", "S1")), GtfsLimits(maxTripsRows = 2))
    }

    @Test
    fun `shapes row budget accepts exact count and rejects one above`() {
        assertParses(gtfsZip(shapes = shapes("S1", "S1")), GtfsLimits(maxShapesRows = 2))
        assertRejected(gtfsZip(shapes = shapes("S1", "S1", "S1")), GtfsLimits(maxShapesRows = 2))
    }

    @Test
    fun `field character budget accepts exact count and rejects one above`() {
        assertParses(gtfsZip(routes = routes(longName = "x".repeat(20))), GtfsLimits(maxFieldChars = 20))
        assertRejected(gtfsZip(routes = routes(longName = "x".repeat(21))), GtfsLimits(maxFieldChars = 20))
    }

    @Test
    fun `unique shape id budget accepts exact count and rejects one above`() {
        assertParses(
            gtfsZip(trips = trips("S1", "S2"), shapes = shapes("S1", "S2")),
            GtfsLimits(maxUniqueShapeIds = 2)
        )
        assertRejected(
            gtfsZip(trips = trips("S1", "S2"), shapes = shapes("S1", "S2")),
            GtfsLimits(maxUniqueShapeIds = 1)
        )
    }

    @Test
    fun `route shape relation budget accepts exact count and rejects one above`() {
        assertParses(
            gtfsZip(trips = trips("S1", "S2"), shapes = shapes("S1", "S2")),
            GtfsLimits(maxRouteShapeRelations = 2)
        )
        assertRejected(
            gtfsZip(trips = trips("S1", "S2"), shapes = shapes("S1", "S2")),
            GtfsLimits(maxRouteShapeRelations = 1)
        )
    }

    @Test
    fun `duplicate trip records do not consume unique or relation budget`() {
        val resultado = parse(
            gtfsZip(trips = trips("S1", "S1"), shapes = shapes("S1")),
            GtfsLimits(maxUniqueShapeIds = 1, maxRouteShapeRelations = 1)
        )
        assertEquals(1, resultado.tracados.getValue("100").size)
    }

    @Test
    fun `zero relation budget rejects before adding a new shape id`() {
        assertRejected(
            gtfsZip(),
            GtfsLimits(maxUniqueShapeIds = 1, maxRouteShapeRelations = 0)
        )
    }

    @Test
    fun `zero unique shape budget rejects before adding a relation`() {
        assertRejected(
            gtfsZip(),
            GtfsLimits(maxUniqueShapeIds = 0, maxRouteShapeRelations = 1)
        )
    }

    @Test
    fun `headers do not count as data rows`() {
        assertParses(
            gtfsZip(routes = routes(1), trips = trips("S1"), shapes = shapes("S1")),
            GtfsLimits(maxRoutesRows = 1, maxTripsRows = 1, maxShapesRows = 1)
        )
    }

    @Test
    fun `rejects duplicate required basenames`() {
        assertRejected(gtfsZip(duplicateRoutes = true))
        assertRejected(gtfsZip(duplicateTrips = true))
        assertRejected(gtfsZip(duplicateShapes = true))
    }

    @Test
    fun `rejects missing required basenames`() {
        assertRejected(gtfsZip(includeRoutes = false))
        assertRejected(gtfsZip(includeTrips = false))
        assertRejected(gtfsZip(includeShapes = false))
    }

    @Test
    fun `shape budget violation propagates instead of becoming optional geometry`() {
        assertRejected(gtfsZip(shapes = shapes("S1")), GtfsLimits(maxShapesRows = 0))
    }

    @Test
    fun `routes byte budget remains enforced`() {
        assertRejected(
            gtfsZip(routes = routes(longName = "x".repeat(8 * 1024 * 1024 + 1))),
            GtfsLimits(maxFieldChars = 8 * 1024 * 1024 + 1)
        )
    }

    @Test
    fun `multibyte UTF-8 content is rejected by physical byte budget`() {
        val conteúdo = routes(longName = "é".repeat(100))
        val bytes = conteúdo.toByteArray(Charsets.UTF_8).size
        assertRejected(
            gtfsZip(routes = conteúdo),
            GtfsLimits(maxRoutesBytes = (bytes - 1).toLong())
        )
    }

    @Test
    fun `shape stream budget does not trust declared entry size`() {
        val conteúdo = shapes("S1")
        val bytes = conteúdo.toByteArray(Charsets.UTF_8).size
        assertRejected(
            gtfsZip(shapes = conteúdo),
            GtfsLimits(maxShapesBytes = (bytes - 1).toLong())
        )
    }

    @Test
    fun `single oversized shape line is rejected before materialization`() {
        val conteúdo = "shape_id,shape_pt_lat,shape_pt_lon,shape_pt_sequence\n" +
            "S1,-22.0,-43.0," + "x".repeat(20_000) + "\n"
        assertRejected(
            gtfsZip(shapes = conteúdo),
            GtfsLimits(maxLineChars = 1_024, maxFieldChars = 30_000)
        )
    }

    @Test
    fun `budget violation preserves previous repository files`() {
        val diretorio = Files.createTempDirectory("gtfs_repository_").toFile()
        val zip = gtfsZip(extraEntries = 1)
        val indice = File(diretorio, "gtfs_rotas.tsv").apply { writeText("100\tAnterior\n") }
        val shapes = File(diretorio, "gtfs_shapes.tsv").apply { writeText("100\t-22.0,-43.0\n") }
        try {
            assertThrows(IOException::class.java) {
                GtfsRepository.aplicarArquivo(zip, diretorio, GtfsLimits(maxZipEntries = 3))
            }
            assertEquals("100\tAnterior\n", indice.readText())
            assertEquals("100\t-22.0,-43.0\n", shapes.readText())
        } finally {
            zip.delete()
            diretorio.deleteRecursively()
        }
    }

    @Test
    fun `failure before second generation file keeps previous generation complete`() {
        val diretorio = Files.createTempDirectory("gtfs_atomic_").toFile()
        val primeira = gtfsZip(routes = routes(longName = "Anterior"), shapes = shapes("S1"))
        val segunda = gtfsZip(routes = routes(longName = "Nova"), shapes = shapes("S2"))
        try {
            GtfsRepository.aplicarArquivo(primeira, diretorio)
            val manifesto = File(diretorio, "gtfs_manifest")
            val idAnterior = manifesto.readText()
            val geraçãoAnterior = File(diretorio, "gtfs_generations/$idAnterior")
            val indiceAnterior = File(geraçãoAnterior, "gtfs_rotas.tsv").readText()
            val shapesAnterior = File(geraçãoAnterior, "gtfs_shapes.tsv").readText()
            assertThrows(IOException::class.java) {
                GtfsRepository.aplicarArquivo(
                    segunda,
                    diretorio,
                    antesDeGravarShapes = { throw IOException("falha injetada") }
                )
            }

            assertEquals(idAnterior, manifesto.readText())
            assertEquals(indiceAnterior, File(geraçãoAnterior, "gtfs_rotas.tsv").readText())
            assertEquals(shapesAnterior, File(geraçãoAnterior, "gtfs_shapes.tsv").readText())
            assertEquals(1, File(diretorio, "gtfs_generations").listFiles().orEmpty().count { !it.name.startsWith(".staging-") })
        } finally {
            primeira.delete()
            segunda.delete()
            diretorio.deleteRecursively()
        }
    }

    @Test
    fun `empty geometry publishes an empty shapes file in the new generation`() {
        val diretorio = Files.createTempDirectory("gtfs_empty_shapes_").toFile()
        val primeira = gtfsZip(shapes = shapes("S1"))
        val semGeometria = gtfsZip(trips = trips("S1"), shapes = shapes("OUTRO"))
        try {
            GtfsRepository.aplicarArquivo(primeira, diretorio)
            val manifesto = File(diretorio, "gtfs_manifest")
            val idAnterior = manifesto.readText()
            assert(File(diretorio, "gtfs_generations/$idAnterior/gtfs_shapes.tsv").readText().isNotEmpty())

            GtfsRepository.aplicarArquivo(semGeometria, diretorio)
            val idAtual = manifesto.readText()
            assert(idAtual != idAnterior)
            assertEquals("", File(diretorio, "gtfs_generations/$idAtual/gtfs_shapes.tsv").readText())
        } finally {
            primeira.delete()
            semGeometria.delete()
            diretorio.deleteRecursively()
        }
    }

    @Test
    fun `shapes above old sampling threshold keeps names and uses 120 points`() {
        val arquivo = File.createTempFile("gtfs_teste_", ".zip")
        try {
            ZipOutputStream(arquivo.outputStream().buffered()).use { zip ->
                zip.putNextEntry(ZipEntry("shapes.txt"))
                val shapes = OutputStreamWriter(zip, Charsets.UTF_8)
                shapes.appendLine("shape_id,shape_pt_lat,shape_pt_lon,shape_pt_sequence")
                repeat(250_001) { indice ->
                    shapes.appendLine("S1,-22.0,$indice,$indice")
                }
                shapes.flush()
                zip.closeEntry()
                zip.adicionar("routes.txt", routes())
                zip.adicionar("trips.txt", trips("S1"))
            }

            val resultado = GtfsArchiveParser.parse(arquivo)

            assertEquals("Central x Zona Sul", resultado.indice["100"])
            assertEquals(120, resultado.tracados.getValue("100").size)
            assertEquals(0.0, resultado.tracados.getValue("100").first().second, 0.0)
            assertEquals(250_000.0, resultado.tracados.getValue("100").last().second, 0.0)
        } finally {
            arquivo.delete()
        }
    }

    @Test
    fun `extrai paradas por sentido e faixas de operacao quando arquivos opcionais existem`() {
        val arquivo = gtfsComParadas()

        val resultado = try {
            GtfsArchiveParser.parse(arquivo)
        } finally {
            arquivo.delete()
        }

        val paradas = resultado.paradas.getValue("100")
        assertEquals(listOf("Central", "Cinelândia"), paradas.filter { it.direcaoId == 0 }.map { it.nome })
        assertEquals(listOf("Gávea", "Cinelândia"), paradas.filter { it.direcaoId == 1 }.map { it.nome })
        assertEquals("Candelária", paradas.first { it.direcaoId == 0 }.destino)
        assertEquals(6 * 3600, paradas.first { it.direcaoId == 0 }.horarioBaseSegundos)

        val faixa = resultado.frequencias.getValue("100").single()
        assertEquals(6 * 3600, faixa.inicioSegundos)
        assertEquals(9 * 3600, faixa.fimSegundos)
        assertEquals(600, faixa.intervaloSegundos)
    }

    @Test
    fun `repositorio publica paradas e frequencias na mesma geracao atomica`() {
        val diretorio = Files.createTempDirectory("gtfs_transit_guide_").toFile()
        val arquivo = gtfsComParadas()
        try {
            GtfsRepository.aplicarArquivo(arquivo, diretorio)
            val geracao = File(diretorio, "gtfs_generations/${File(diretorio, "gtfs_manifest").readText()}")

            val paradas = File(geracao, "gtfs_stops.tsv").readText()
            val frequencias = File(geracao, "gtfs_frequencies.tsv").readText()

            assert(paradas.contains("100\t0\tCandelária\t0\tP1\tCentral"))
            assert(frequencias.contains("100\t0\tCandelária\t21600\t32400\t600"))
        } finally {
            arquivo.delete()
            diretorio.deleteRecursively()
        }
    }

    private fun gtfsComParadas(): File = gtfsZip(
            trips = buildString {
                appendLine("trip_id,route_id,service_id,trip_headsign,direction_id,shape_id")
                appendLine("T0,R1,U_REG,Candelária,0,S1")
                appendLine("T1,R1,U_REG,Gávea,1,S2")
            },
            shapes = shapes("S1", "S2"),
            stops = buildString {
                appendLine("stop_id,stop_name,stop_lat,stop_lon")
                appendLine("P1,Central,-22.9000,-43.1900")
                appendLine("P2,Cinelândia,-22.9100,-43.1800")
                appendLine("P3,Gávea,-22.9700,-43.2200")
            },
            stopTimes = buildString {
                appendLine("trip_id,stop_sequence,stop_id,arrival_time,departure_time")
                appendLine("T0,0,P1,06:00:00,06:00:00")
                appendLine("T0,1,P2,06:05:00,06:05:00")
                appendLine("T1,0,P3,06:00:00,06:00:00")
                appendLine("T1,1,P2,06:08:00,06:08:00")
            },
            frequencies = buildString {
                appendLine("trip_id,start_time,end_time,headway_secs,exact_times")
                appendLine("T0,06:00:00,09:00:00,600,0")
            }
        )

    private fun assertParses(zip: File, limits: GtfsLimits = GtfsLimits()) {
        try {
            GtfsArchiveParser.parse(zip, limits)
        } finally {
            zip.delete()
        }
    }

    private fun assertRejected(zip: File, limits: GtfsLimits = GtfsLimits()) {
        try {
            assertThrows(IOException::class.java) { GtfsArchiveParser.parse(zip, limits) }
        } finally {
            zip.delete()
        }
    }

    private fun parse(zip: File, limits: GtfsLimits): GtfsArchiveParser.Resultado =
        try {
            GtfsArchiveParser.parse(zip, limits)
        } finally {
            zip.delete()
        }

    private fun routes(rows: Int = 1, longName: String = "Central x Zona Sul"): String =
        buildString {
            appendLine("route_id,route_short_name,route_long_name")
            repeat(rows) { appendLine("R" + (it + 1) + "," + (100 + it) + "," + longName) }
        }

    private fun trips(vararg shapeIds: String): String =
        buildString {
            appendLine("route_id,shape_id")
            shapeIds.forEach { appendLine("R1," + it) }
        }

    private fun shapes(vararg shapeIds: String): String =
        buildString {
            appendLine("shape_id,shape_pt_lat,shape_pt_lon,shape_pt_sequence")
            shapeIds.forEachIndexed { index, shapeId ->
                appendLine(shapeId + ",-22.0," + (-43.0 + index) + "," + index)
            }
        }

    private fun gtfsZip(
        routes: String = routes(),
        trips: String = trips("S1"),
        shapes: String = shapes("S1"),
        extraEntries: Int = 0,
        includeRoutes: Boolean = true,
        includeTrips: Boolean = true,
        includeShapes: Boolean = true,
        duplicateRoutes: Boolean = false,
        duplicateTrips: Boolean = false,
        duplicateShapes: Boolean = false,
        stops: String? = null,
        stopTimes: String? = null,
        frequencies: String? = null
    ): File {
        val arquivo = File.createTempFile("gtfs_teste_", ".zip")
        ZipOutputStream(arquivo.outputStream().buffered()).use { zip ->
            if (includeRoutes) zip.adicionar("routes.txt", routes)
            if (duplicateRoutes) zip.adicionar("nested/routes.txt", routes)
            if (includeTrips) zip.adicionar("trips.txt", trips)
            if (duplicateTrips) zip.adicionar("nested/trips.txt", trips)
            if (includeShapes) zip.adicionar("shapes.txt", shapes)
            if (duplicateShapes) zip.adicionar("nested/shapes.txt", shapes)
            stops?.let { zip.adicionar("stops.txt", it) }
            stopTimes?.let { zip.adicionar("stop_times.txt", it) }
            frequencies?.let { zip.adicionar("frequencies.txt", it) }
            repeat(extraEntries) { indice -> zip.adicionar("extra_" + indice + ".txt", "extra") }
        }
        return arquivo
    }

    private fun ZipOutputStream.adicionar(nome: String, conteudo: String) {
        putNextEntry(ZipEntry(nome))
        write(conteudo.toByteArray(Charsets.UTF_8))
        closeEntry()
    }
}
