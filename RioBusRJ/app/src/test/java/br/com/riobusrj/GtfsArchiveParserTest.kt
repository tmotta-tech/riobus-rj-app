package br.com.riobusrj

import br.com.riobusrj.data.repository.GtfsRepository
import br.com.riobusrj.data.source.GtfsArchiveParser
import br.com.riobusrj.data.source.GtfsLimits
import br.com.riobusrj.data.source.GtfsDateUtil
import br.com.riobusrj.data.source.GtfsServiceCalendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.OutputStreamWriter
import java.nio.file.Files
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class GtfsArchiveParserTest {

    @Test
    fun `dia de servico usa fuso do Rio perto da meia noite`() {
        val instanteUtc = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(2026, Calendar.SEPTEMBER, 22, 2, 30, 0)
        }.timeInMillis

        assertEquals(20260921, GtfsDateUtil.hoje(instanteUtc))
    }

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
            { GtfsLimits(maxCalendarRows = -1) },
            { GtfsLimits(maxCalendarDatesRows = -1) },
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
    fun `trips aceita BOM CRLF linhas vazias e ultima linha sem terminador`() {
        val conteudo = "\uFEFFroute_id,shape_id\r\n\r\nR1,S1\rR1,S1"
        val resultado = parse(gtfsZip(trips = conteudo), GtfsLimits(maxTripsRows = 2))

        assertEquals(listOf(-22.0 to -43.0), resultado.tracados.getValue("100"))
    }

    @Test
    fun `trips preserva o limite em bytes UTF-8 e rejeita linha longa mesmo com campos curtos`() {
        val conteudo = "route_id,shape_id\nR1,S1" + ",é".repeat(32)
        val bytes = conteudo.toByteArray(Charsets.UTF_8).size.toLong()
        assertParses(gtfsZip(trips = conteudo), GtfsLimits(maxTripsBytes = bytes))
        assertRejected(gtfsZip(trips = conteudo), GtfsLimits(maxTripsBytes = bytes - 1))
        assertRejected(gtfsZip(trips = conteudo), GtfsLimits(maxLineChars = 64))
    }

    @Test
    fun `trips verifica o limite de campo em coluna opcional`() {
        val conteudo = "route_id,shape_id,trip_headsign\nR1,S1," + "a".repeat(31)
        assertParses(gtfsZip(trips = conteudo), GtfsLimits(maxFieldChars = 31))
        assertRejected(gtfsZip(trips = conteudo), GtfsLimits(maxFieldChars = 30))
    }

    @Test
    fun `trips verifica o limite em bytes mesmo sem route_id no cabecalho`() {
        val conteudo = "trip_id\n" + "T1\n".repeat(4_000)
        assertRejected(gtfsZip(trips = conteudo), GtfsLimits(maxTripsBytes = 9_000))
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
    fun `geracao guarda o route_id de cada linha para achar linhas renumeradas`() {
        val diretorio = Files.createTempDirectory("gtfs_route_ids_").toFile()
        val zip = gtfsZip(routes = routes(rows = 2))
        try {
            GtfsRepository.aplicarArquivo(zip, diretorio)

            val geracao = File(diretorio, "gtfs_generations/${File(diretorio, "gtfs_manifest").readText()}")
            assertEquals(
                setOf("R1	100", "R2	101"),
                File(geracao, "gtfs_route_ids.tsv").readLines().filter { it.isNotBlank() }.toSet()
            )
        } finally {
            zip.delete()
            diretorio.deleteRecursively()
        }
    }

    @Test
    fun `validade do feed vem do feed_info e problema nele nao derruba o GTFS`() {
        fun validade(feedInfo: String?) = parse(gtfsZip(feedInfo = feedInfo), GtfsLimits()).fimDeValidade

        assertEquals(20261231, validade("\uFEFFfeed_publisher_name,feed_end_date\r\n\"SMTR, Rio\",20261231\r\n"))
        assertEquals(null, validade(null))
        assertEquals(null, validade("feed_publisher_name\nSMTR\n"))
        assertEquals(null, validade("feed_publisher_name,feed_end_date\nSMTR,31/12/2026\n"))
        assertEquals(null, validade("feed_end_date\n20261231\n" + "x".repeat(70 * 1024)))
    }

    @Test
    fun `geracao guarda a validade do feed`() {
        val diretorio = Files.createTempDirectory("gtfs_validade_").toFile()
        val zip = gtfsZip(feedInfo = "feed_publisher_name,feed_end_date\nSMTR,20261231\n")
        try {
            GtfsRepository.aplicarArquivo(zip, diretorio)

            val geracao = File(diretorio, "gtfs_generations/${File(diretorio, "gtfs_manifest").readText()}")
            assertEquals("20261231", File(geracao, "gtfs_validade.tsv").readText().trim())
        } finally {
            zip.delete()
            diretorio.deleteRecursively()
        }
    }

    @Test
    fun `manifesto em backup e recuperado antes da proxima publicacao`() {
        val diretorio = Files.createTempDirectory("gtfs_manifest_recovery_").toFile()
        val primeira = gtfsZip(routes = routes(longName = "Anterior"), shapes = shapes("S1"))
        val segunda = gtfsZip(routes = routes(longName = "Nova"), shapes = shapes("S2"))
        try {
            GtfsRepository.aplicarArquivo(primeira, diretorio)
            val manifesto = File(diretorio, "gtfs_manifest")
            val backup = File(diretorio, "gtfs_manifest.bak")
            check(manifesto.renameTo(backup))

            GtfsRepository.aplicarArquivo(segunda, diretorio)

            val geracao = File(diretorio, "gtfs_generations/${manifesto.readText()}")
            assertEquals(false, backup.exists())
            assertEquals(true, File(geracao, "gtfs_rotas.tsv").readText().contains("Nova"))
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
    fun `tracado por sentido usa o shape com mais viagens e a geracao o grava`() {
        val arquivo = gtfsZip(
            trips = buildString {
                appendLine("trip_id,route_id,direction_id,shape_id")
                appendLine("T1,R1,0,IDA")
                appendLine("T2,R1,0,IDA")
                appendLine("T3,R1,0,VARIANTE")
                appendLine("T4,R1,1,VOLTA")
                appendLine("T5,R1,,SEM_SENTIDO")
            },
            shapes = buildString {
                appendLine("shape_id,shape_pt_lat,shape_pt_lon,shape_pt_sequence")
                appendLine("IDA,-22.0,-43.0,0")
                appendLine("IDA,-22.1,-43.0,1")
                appendLine("VARIANTE,-22.0,-43.0,0")
                appendLine("VARIANTE,-22.1,-43.0,1")
                appendLine("VARIANTE,-22.2,-43.0,2")
                appendLine("VOLTA,-22.1,-43.1,0")
                appendLine("VOLTA,-22.0,-43.1,1")
                appendLine("SEM_SENTIDO,-22.0,-43.2,0")
                appendLine("SEM_SENTIDO,-22.1,-43.2,1")
            }
        )
        val diretorio = Files.createTempDirectory("gtfs_sentido_").toFile()
        try {
            val resultado = GtfsArchiveParser.parse(arquivo)
            // O geral continua o maior shape; por sentido vale o mais usado.
            assertEquals(3, resultado.tracados.getValue("100").size)
            val porSentido = resultado.tracadosPorSentido.getValue("100")
            assertEquals(setOf(0, 1), porSentido.keys)
            assertEquals(listOf(-22.0 to -43.0, -22.1 to -43.0), porSentido.getValue(0))
            assertEquals(listOf(-22.1 to -43.1, -22.0 to -43.1), porSentido.getValue(1))

            GtfsRepository.aplicarArquivo(arquivo, diretorio)
            val id = File(diretorio, "gtfs_manifest").readText()
            val linhas = File(diretorio, "gtfs_generations/$id/${GtfsRepository.ARQUIVO_SHAPES_SENTIDO}").readLines()
            assertEquals(
                setOf("100\t0\t-22.00000,-43.00000;-22.10000,-43.00000", "100\t1\t-22.10000,-43.10000;-22.00000,-43.10000"),
                linhas.toSet()
            )
        } finally {
            arquivo.delete()
            diretorio.deleteRecursively()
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
    fun `paradas preferem servico ativo e caem para qualquer trip quando o sentido nao opera na data`() {
        val arquivo = gtfsZip(
            trips = buildString {
                appendLine("trip_id,route_id,service_id,trip_headsign,direction_id,shape_id")
                appendLine("T_UTIL0,R1,UTIL,Util,0,S1")
                appendLine("T_DOM0,R1,DOM,Domingo,0,S1")
                appendLine("T_UTIL1,R1,UTIL,Volta util,1,S1")
            },
            stops = buildString {
                appendLine("stop_id,stop_name,stop_lat,stop_lon")
                appendLine("P1,Central,-22.9000,-43.1900")
                appendLine("P2,Cinelândia,-22.9100,-43.1800")
                appendLine("P3,Gávea,-22.9700,-43.2200")
            },
            stopTimes = buildString {
                appendLine("trip_id,stop_sequence,stop_id,arrival_time")
                appendLine("T_UTIL0,0,P1,06:00:00")
                appendLine("T_DOM0,0,P2,07:00:00")
                appendLine("T_UTIL1,0,P3,08:00:00")
            },
            calendar = buildString {
                appendLine("service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date")
                appendLine("UTIL,1,1,1,1,1,0,0,20260901,20260930")
                appendLine("DOM,0,0,0,0,0,0,1,20260901,20260930")
            }
        )

        // 06/09/2026 é domingo: só DOM opera. O sentido 1 não tem serviço nesse dia,
        // mas precisa manter paradas para não esvaziar o guia até o próximo download.
        val resultado = try {
            GtfsArchiveParser.parse(arquivo, dataReferencia = 20260906)
        } finally {
            arquivo.delete()
        }

        val paradas = resultado.paradas.getValue("100")
        assertEquals(listOf("Cinelândia"), paradas.filter { it.direcaoId == 0 }.map { it.nome })
        assertEquals(listOf("Gávea"), paradas.filter { it.direcaoId == 1 }.map { it.nome })
    }

    @Test
    fun `frequencias usam service_id e excluem servico inativo pela data`() {
        val arquivo = gtfsComServicos(
            calendario = buildString {
                appendLine("service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date")
                appendLine("ATIVO,1,0,0,0,0,0,0,20260901,20260930")
                appendLine("INATIVO,0,1,0,0,0,0,0,20260901,20260930")
            },
            frequencias = buildString {
                appendLine("trip_id,start_time,end_time,headway_secs")
                appendLine("T_ATIVO,06:00:00,09:00:00,600")
                appendLine("T_INATIVO,10:00:00,12:00:00,900")
            }
        )

        val resultado = try {
            GtfsArchiveParser.parse(arquivo, dataReferencia = 20260907)
        } finally {
            arquivo.delete()
        }

        assertEquals(listOf(6 * 3600), resultado.frequencias.getValue("100").map { it.inicioSegundos })
        assertEquals(
            setOf("ATIVO", "INATIVO"),
            resultado.frequenciasPorServico.getValue("100").map { it.serviceId }.toSet()
        )
    }

    @Test
    fun `calendar_dates sobrescreve calendario semanal e permite servico extra`() {
        val arquivo = gtfsComServicos(
            calendario = buildString {
                appendLine("service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date")
                appendLine("BASE,1,0,0,0,0,0,0,20260901,20260930")
                appendLine("EXTRA,0,0,0,0,0,0,0,20260901,20260930")
            },
            calendarDates = buildString {
                appendLine("service_id,date,exception_type")
                appendLine("BASE,20260907,2")
                appendLine("EXTRA,20260907,1")
            },
            trips = buildString {
                appendLine("trip_id,route_id,service_id,trip_headsign,direction_id,shape_id")
                appendLine("T_BASE,R1,BASE,Base,0,S1")
                appendLine("T_EXTRA,R1,EXTRA,Extra,1,S1")
            },
            frequencias = buildString {
                appendLine("trip_id,start_time,end_time,headway_secs")
                appendLine("T_BASE,06:00:00,09:00:00,600")
                appendLine("T_EXTRA,10:00:00,12:00:00,900")
            }
        )

        val resultado = try {
            GtfsArchiveParser.parse(arquivo, dataReferencia = 20260907)
        } finally {
            arquivo.delete()
        }

        assertEquals(listOf(10 * 3600), resultado.frequencias.getValue("100").map { it.inicioSegundos })
    }

    @Test
    fun `calendar_dates define servico exclusivo mesmo com calendario semanal presente`() {
        val arquivo = gtfsComServicos(
            calendario = buildString {
                appendLine("service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date")
                appendLine("BASE,1,0,0,0,0,0,0,20260901,20260930")
            },
            calendarDates = buildString {
                appendLine("service_id,date,exception_type")
                appendLine("DESCONHECIDO,20260908,1")
            },
            trips = buildString {
                appendLine("trip_id,route_id,service_id,trip_headsign,direction_id,shape_id")
                appendLine("T_BASE,R1,BASE,Base,0,S1")
                appendLine("T_OUTRO,R1,DESCONHECIDO,Outro,1,S1")
            },
            frequencias = buildString {
                appendLine("trip_id,start_time,end_time,headway_secs")
                appendLine("T_BASE,06:00:00,09:00:00,600")
                appendLine("T_OUTRO,10:00:00,12:00:00,900")
            }
        )

        try {
            val segunda = GtfsArchiveParser.parse(arquivo, dataReferencia = 20260907)
            val terca = GtfsArchiveParser.parse(arquivo, dataReferencia = 20260908)
            val quarta = GtfsArchiveParser.parse(arquivo, dataReferencia = 20260909)

            assertEquals(listOf(6 * 3600), segunda.frequencias.getValue("100").map { it.inicioSegundos })
            assertEquals(listOf(10 * 3600), terca.frequencias.getValue("100").map { it.inicioSegundos })
            assertTrue(quarta.frequencias.isEmpty())
            assertEquals(setOf("BASE"), terca.calendarios.keys)
            assertEquals(mapOf("DESCONHECIDO" to mapOf(20260908 to 1)), terca.excecoesCalendario)
        } finally {
            arquivo.delete()
        }
    }

    @Test
    fun `calendario opcional invalido nao apaga guia de frequencias`() {
        val arquivo = gtfsComServicos(
            calendario = buildString {
                appendLine("service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date")
                appendLine("ATIVO,2,0,0,0,0,0,0,20260901,20260930")
            },
            trips = buildString {
                appendLine("trip_id,route_id,service_id,trip_headsign,direction_id,shape_id")
                appendLine("T_ATIVO,R1,ATIVO,Ativo,0,S1")
            },
            frequencias = buildString {
                appendLine("trip_id,start_time,end_time,headway_secs")
                appendLine("T_ATIVO,06:00:00,09:00:00,600")
            }
        )

        val resultado = try {
            GtfsArchiveParser.parse(arquivo, dataReferencia = 20260907)
        } finally {
            arquivo.delete()
        }

        assertEquals(listOf(6 * 3600), resultado.frequencias.getValue("100").map { it.inicioSegundos })
        assertEquals(emptyMap<String, GtfsServiceCalendar>(), resultado.calendarios)
    }

    @Test
    fun `calendar_dates sozinho define todas as datas de servico`() {
        val arquivo = gtfsZip(
            trips = buildString {
                appendLine("trip_id,route_id,service_id,trip_headsign,direction_id,shape_id")
                appendLine("T_EXTRA,R1,EXTRA,Extra,0,S1")
            },
            calendarDates = buildString {
                appendLine("service_id,date,exception_type")
                appendLine("EXTRA,20260907,1")
            },
            frequencies = buildString {
                appendLine("trip_id,start_time,end_time,headway_secs")
                appendLine("T_EXTRA,10:00:00,12:00:00,900")
            }
        )

        val resultado = try {
            GtfsArchiveParser.parse(arquivo, dataReferencia = 20260907)
        } finally {
            arquivo.delete()
        }

        assertEquals(listOf(10 * 3600), resultado.frequencias.getValue("100").map { it.inicioSegundos })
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

    @Test
    fun `repositorio persiste calendario e service id na mesma geracao`() {
        val diretorio = Files.createTempDirectory("gtfs_calendar_generation_").toFile()
        val arquivo = gtfsComServicos(
            calendario = buildString {
                appendLine("service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date")
                appendLine("TODOS,1,1,1,1,1,1,1,20200101,20991231")
            },
            trips = buildString {
                appendLine("trip_id,route_id,service_id,trip_headsign,direction_id,shape_id")
                appendLine("T_TODOS,R1,TODOS,Centro,0,S1")
            },
            frequencias = buildString {
                appendLine("trip_id,start_time,end_time,headway_secs")
                appendLine("T_TODOS,06:00:00,09:00:00,600")
            }
        )
        try {
            GtfsRepository.aplicarArquivo(arquivo, diretorio)
            val geracao = File(diretorio, "gtfs_generations/${File(diretorio, "gtfs_manifest").readText()}")

            assertEquals(
                "100\t0\tCentro\t21600\t32400\t600\tTODOS\n",
                File(geracao, "gtfs_frequencies.tsv").readText()
            )
            assertEquals(
                "TODOS\t1\t1\t1\t1\t1\t1\t1\t20200101\t20991231\n",
                File(geracao, "gtfs_calendar.tsv").readText()
            )
            assertEquals("", File(geracao, "gtfs_calendar_dates.tsv").readText())
        } finally {
            arquivo.delete()
            diretorio.deleteRecursively()
        }
    }

    @Test
    fun `service id ausente nao reaparece apos persistencia com calendario`() {
        val diretorio = Files.createTempDirectory("gtfs_missing_service_").toFile()
        val arquivo = gtfsComServicos(
            calendario = buildString {
                appendLine("service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date")
                appendLine("VALIDO,1,1,1,1,1,1,1,20200101,20991231")
            },
            trips = buildString {
                appendLine("trip_id,route_id,service_id,trip_headsign,direction_id,shape_id")
                appendLine("T_SEM_SERVICO,R1,,Centro,0,S1")
            },
            frequencias = buildString {
                appendLine("trip_id,start_time,end_time,headway_secs")
                appendLine("T_SEM_SERVICO,06:00:00,09:00:00,600")
            }
        )
        try {
            GtfsRepository.aplicarArquivo(arquivo, diretorio)
            val geracao = File(diretorio, "gtfs_generations/${File(diretorio, "gtfs_manifest").readText()}")

            assertEquals("", File(geracao, "gtfs_frequencies.tsv").readText())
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
        frequencies: String? = null,
        calendar: String? = null,
        calendarDates: String? = null,
        feedInfo: String? = null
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
            calendar?.let { zip.adicionar("calendar.txt", it) }
            calendarDates?.let { zip.adicionar("calendar_dates.txt", it) }
            feedInfo?.let { zip.adicionar("feed_info.txt", it) }
            repeat(extraEntries) { indice -> zip.adicionar("extra_" + indice + ".txt", "extra") }
        }
        return arquivo
    }

    private fun gtfsComServicos(
        calendario: String,
        calendarDates: String? = null,
        trips: String = buildString {
            appendLine("trip_id,route_id,service_id,trip_headsign,direction_id,shape_id")
            appendLine("T_ATIVO,R1,ATIVO,Ativo,0,S1")
            appendLine("T_INATIVO,R1,INATIVO,Inativo,1,S1")
        },
        frequencias: String
    ): File = gtfsZip(
        trips = trips,
        calendar = calendario,
        calendarDates = calendarDates,
        frequencies = frequencias
    )

    private fun ZipOutputStream.adicionar(nome: String, conteudo: String) {
        putNextEntry(ZipEntry(nome))
        write(conteudo.toByteArray(Charsets.UTF_8))
        closeEntry()
    }
}
