package br.com.riobusrj.data.source

import br.com.riobusrj.data.model.FaixaHorarioGtfs
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

internal data class GtfsLimits(
    val maxZipEntries: Int = 64,
    val maxRoutesRows: Int = 25_000,
    val maxTripsRows: Int = 1_000_000,
    val maxShapesRows: Int = 2_000_000,
    val maxStopsRows: Int = 50_000,
    val maxStopTimesRows: Int = 3_000_000,
    val maxFrequenciesRows: Int = 100_000,
    val maxFieldChars: Int = 256,
    val maxUniqueShapeIds: Int = 200_000,
    val maxRouteShapeRelations: Int = 500_000,
    val maxRoutesBytes: Long = 8L * 1024 * 1024,
    val maxTripsBytes: Long = 30L * 1024 * 1024,
    val maxShapesBytes: Long = 80L * 1024 * 1024,
    val maxStopsBytes: Long = 8L * 1024 * 1024,
    val maxStopTimesBytes: Long = 120L * 1024 * 1024,
    val maxFrequenciesBytes: Long = 8L * 1024 * 1024,
    val maxLineChars: Int = 4 * 1024
) {
    init {
        require(maxZipEntries >= 0) { "maxZipEntries não pode ser negativo" }
        require(maxRoutesRows >= 0) { "maxRoutesRows não pode ser negativo" }
        require(maxTripsRows >= 0) { "maxTripsRows não pode ser negativo" }
        require(maxShapesRows >= 0) { "maxShapesRows não pode ser negativo" }
        require(maxStopsRows >= 0) { "maxStopsRows não pode ser negativo" }
        require(maxStopTimesRows >= 0) { "maxStopTimesRows não pode ser negativo" }
        require(maxFrequenciesRows >= 0) { "maxFrequenciesRows não pode ser negativo" }
        require(maxFieldChars >= 0) { "maxFieldChars não pode ser negativo" }
        require(maxUniqueShapeIds >= 0) { "maxUniqueShapeIds não pode ser negativo" }
        require(maxRouteShapeRelations >= 0) { "maxRouteShapeRelations não pode ser negativo" }
        require(maxRoutesBytes >= 0) { "maxRoutesBytes não pode ser negativo" }
        require(maxTripsBytes >= 0) { "maxTripsBytes não pode ser negativo" }
        require(maxShapesBytes >= 0) { "maxShapesBytes não pode ser negativo" }
        require(maxStopsBytes >= 0) { "maxStopsBytes não pode ser negativo" }
        require(maxStopTimesBytes >= 0) { "maxStopTimesBytes não pode ser negativo" }
        require(maxFrequenciesBytes >= 0) { "maxFrequenciesBytes não pode ser negativo" }
        require(maxLineChars >= 0) { "maxLineChars não pode ser negativo" }
    }
}

internal object GtfsArchiveParser {

    data class Resultado(
        val indice: Map<String, String>,
        val tracados: Map<String, List<Pair<Double, Double>>>,
        val paradas: Map<String, List<ParadaLinhaGtfs>> = emptyMap(),
        val frequencias: Map<String, List<FaixaHorarioGtfs>> = emptyMap()
    )

    private data class Entradas(
        val routes: ZipEntry,
        val trips: ZipEntry,
        val shapes: ZipEntry,
        val stops: ZipEntry?,
        val stopTimes: ZipEntry?,
        val frequencies: ZipEntry?
    )

    private data class Trips(
        val routeIdParaShapes: Map<String, Set<String>>,
        val shapeIds: Set<String>,
        val porTripId: Map<String, TripInfo> = emptyMap(),
        val representativos: Set<String> = emptySet()
    )

    private data class TripInfo(
        val codigo: String,
        val direcaoId: Int?,
        val destino: String
    )

    private data class ParadaBase(
        val nome: String,
        val latitude: Double,
        val longitude: Double
    )

    private class GtfsBudgetExceeded(message: String) : IOException(message)

    private const val PONTOS_POR_TRACADO = 120

    fun parse(arquivo: File, limits: GtfsLimits = GtfsLimits()): Resultado = ZipFile(arquivo).use { zip ->
        val entries = zip.localizarEntradas(limits)
        val rotas = zip.getInputStream(entries.routes).use { input ->
            String(input.lerLimitado(limits.maxRoutesBytes, "routes.txt"), Charsets.UTF_8)
                .also { validarRotas(it, limits) }
                .let(GtfsRoutesParser::parse)
        }
        val indice = GtfsRoutesParser.indicePorCodigo(rotas)
        if (indice.isEmpty()) throw IOException("routes.txt vazio ou formato inesperado")

        val routeIdParaCodigo = rotas.associate { it.routeId to it.shortName.uppercase() }
        val trips = try {
            zip.getInputStream(entries.trips).use { input ->
                parseTrips(
                    String(input.lerLimitado(limits.maxTripsBytes, "trips.txt"), Charsets.UTF_8),
                    routeIdParaCodigo,
                    limits
                )
            }
        } catch (erro: IOException) {
            if (erro is GtfsBudgetExceeded) throw erro
            Trips(emptyMap(), emptySet())
        }

        val tracados = try {
            if (trips.routeIdParaShapes.isEmpty()) {
                emptyMap()
            } else {
                val shapePontos = parseShapes(zip, entries.shapes, trips.shapeIds, limits)
                montarTracados(routeIdParaCodigo, trips.routeIdParaShapes, shapePontos)
            }
        } catch (erro: IOException) {
            if (erro is GtfsBudgetExceeded) throw erro
            // Os nomes das linhas continuam válidos mesmo quando a geometria é rejeitada.
            emptyMap()
        }

        val paradas = if (entries.stops != null && entries.stopTimes != null && trips.representativos.isNotEmpty()) {
            runCatching { parseParadas(zip, entries.stops, entries.stopTimes, trips, limits) }
                .getOrElse { erro -> if (erro is GtfsBudgetExceeded) throw erro else emptyMap() }
        } else {
            emptyMap()
        }
        val frequencias = if (entries.frequencies != null && trips.porTripId.isNotEmpty()) {
            runCatching { parseFrequencias(zip, entries.frequencies, trips, limits) }
                .getOrElse { erro -> if (erro is GtfsBudgetExceeded) throw erro else emptyMap() }
        } else {
            emptyMap()
        }

        Resultado(indice, tracados, paradas, frequencias)
    }

    private fun validarRotas(conteudo: String, limits: GtfsLimits) {
        val linhas = conteudo.lineSequence()
            .map { it.trim('\uFEFF', '\r') }
            .filter { it.isNotBlank() }
            .iterator()
        if (!linhas.hasNext()) return

        validarCampos(GtfsRoutesParser.splitCsv(linhas.next()), limits, "routes.txt")
        var rows = 0
        while (linhas.hasNext()) {
            val campos = GtfsRoutesParser.splitCsv(linhas.next())
            rows++
            if (rows > limits.maxRoutesRows) excedeu("routes.txt excedeu o limite de linhas")
            validarCampos(campos, limits, "routes.txt")
        }
    }

    private fun parseTrips(
        conteudo: String,
        routeIdParaCodigo: Map<String, String>,
        limits: GtfsLimits
    ): Trips {
        val linhas = conteudo.lineSequence().iterator()
        if (!linhas.hasNext()) return Trips(emptyMap(), emptySet())
        val header = GtfsRoutesParser.splitCsv(linhas.next().trim('\uFEFF', '\r'))
            .map { it.trim().lowercase() }
        validarCampos(header, limits, "trips.txt")
        val iRoute = header.indexOf("route_id")
        val iShape = header.indexOf("shape_id")
        if (iRoute < 0) return Trips(emptyMap(), emptySet())
        val iTrip = header.indexOf("trip_id")
        val iDirecao = header.indexOf("direction_id")
        val iDestino = header.indexOf("trip_headsign")

        val routeIdParaShapes = HashMap<String, MutableSet<String>>()
        val shapeIds = HashSet<String>()
        val porTripId = HashMap<String, TripInfo>()
        val representativoPorSentido = LinkedHashMap<String, String>()
        var rows = 0
        var relations = 0
        while (linhas.hasNext()) {
            val linha = linhas.next().trim('\r')
            if (linha.isBlank()) continue
            val colunas = GtfsRoutesParser.splitCsv(linha)
            rows++
            if (rows > limits.maxTripsRows) excedeu("trips.txt excedeu o limite de linhas")
            validarCampos(colunas, limits, "trips.txt")
            val routeId = colunas.getOrNull(iRoute)?.trim().orEmpty()
            val shapeId = if (iShape >= 0) colunas.getOrNull(iShape)?.trim().orEmpty() else ""
            if (routeId.isNotEmpty() && shapeId.isNotEmpty()) {
                val shapesDaRota = routeIdParaShapes[routeId]
                val isNewShape = shapeId !in shapeIds
                val isNewRelation = shapesDaRota == null || shapeId !in shapesDaRota
                if (isNewShape && shapeIds.size >= limits.maxUniqueShapeIds) {
                    excedeu("trips.txt excedeu o limite de shape_ids")
                }
                if (isNewRelation && relations >= limits.maxRouteShapeRelations) {
                    excedeu("trips.txt excedeu o limite de relações rota-shape")
                }
                if (isNewShape) shapeIds += shapeId
                if (isNewRelation) {
                    val destino = shapesDaRota ?: linkedSetOf<String>().also { routeIdParaShapes[routeId] = it }
                    destino += shapeId
                    relations++
                }
            }
            val tripId = if (iTrip >= 0) colunas.getOrNull(iTrip)?.trim().orEmpty() else ""
            val codigo = routeIdParaCodigo[routeId]
            if (tripId.isNotEmpty() && codigo != null) {
                val direcaoId = if (iDirecao >= 0) colunas.getOrNull(iDirecao)?.trim()?.toIntOrNull() else null
                val destino = if (iDestino >= 0) colunas.getOrNull(iDestino)?.trim().orEmpty() else ""
                porTripId[tripId] = TripInfo(codigo, direcaoId, destino)
                representativoPorSentido.putIfAbsent("$codigo:${direcaoId ?: -1}", tripId)
            }
        }
        return Trips(routeIdParaShapes, shapeIds, porTripId, representativoPorSentido.values.toSet())
    }

    private fun parseShapes(
        zip: ZipFile,
        entry: ZipEntry,
        shapeIds: Set<String>,
        limits: GtfsLimits
    ): Map<String, List<Pair<Double, Double>>> {
        val contagens = HashMap<String, Int>()
        zip.getInputStream(entry).contado(limits.maxShapesBytes, "shapes.txt")
            .bufferedReader(Charsets.UTF_8).use { reader ->
            percorrerShapes(reader, shapeIds, limits) { shapeId, _, _, _ ->
                contagens[shapeId] = (contagens[shapeId] ?: 0) + 1
            }
        }
        if (contagens.isEmpty()) return emptyMap()

        val estados = contagens.mapValuesTo(HashMap()) { (_, total) -> EstadoAmostragem(total) }
        zip.getInputStream(entry).contado(limits.maxShapesBytes, "shapes.txt")
            .bufferedReader(Charsets.UTF_8).use { reader ->
            percorrerShapes(reader, shapeIds, limits) { shapeId, sequencia, latitude, longitude ->
                estados[shapeId]?.adicionar(sequencia, latitude, longitude)
            }
        }

        return estados.mapValues { (_, estado) ->
            estado.pontos.sortedBy { it.first }.map { it.second to it.third }
        }
    }

    private fun parseParadas(
        zip: ZipFile,
        stopsEntry: ZipEntry,
        stopTimesEntry: ZipEntry,
        trips: Trips,
        limits: GtfsLimits
    ): Map<String, List<ParadaLinhaGtfs>> {
        val stops = parseStops(zip, stopsEntry, limits)
        if (stops.isEmpty()) return emptyMap()
        val resultado = HashMap<String, MutableList<ParadaLinhaGtfs>>()
        zip.getInputStream(stopTimesEntry).contado(limits.maxStopTimesBytes, "stop_times.txt")
            .bufferedReader(Charsets.UTF_8).use { reader ->
                val primeira = lerLinhaLimitada(reader, limits, "stop_times.txt") ?: return emptyMap()
                val header = GtfsRoutesParser.splitCsv(primeira.trim('\uFEFF', '\r'))
                    .map { it.trim().lowercase() }
                validarCampos(header, limits, "stop_times.txt")
                val iTrip = header.indexOf("trip_id")
                val iSeq = header.indexOf("stop_sequence")
                val iStop = header.indexOf("stop_id")
                val iArrival = header.indexOf("arrival_time")
                if (iTrip < 0 || iSeq < 0 || iStop < 0) return emptyMap()
                var rows = 0
                var linha = lerLinhaLimitada(reader, limits, "stop_times.txt")
                while (linha != null) {
                    val campos = GtfsRoutesParser.splitCsv(linha)
                    rows++
                    if (rows > limits.maxStopTimesRows) excedeu("stop_times.txt excedeu o limite de linhas")
                    validarCampos(campos, limits, "stop_times.txt")
                    val tripId = campos.getOrNull(iTrip)?.trim().orEmpty()
                    if (tripId in trips.representativos) {
                        val info = trips.porTripId[tripId]
                        val stopId = campos.getOrNull(iStop)?.trim().orEmpty()
                        val parada = stops[stopId]
                        val sequencia = campos.getOrNull(iSeq)?.trim()?.toIntOrNull()
                        if (info != null && parada != null && sequencia != null) {
                            resultado.getOrPut(info.codigo) { ArrayList() } += ParadaLinhaGtfs(
                                stopId = stopId,
                                nome = parada.nome,
                                latitude = parada.latitude,
                                longitude = parada.longitude,
                                sequencia = sequencia,
                                direcaoId = info.direcaoId,
                                destino = info.destino,
                                horarioBaseSegundos = if (iArrival >= 0) {
                                    parseHorarioSegundos(campos.getOrNull(iArrival))
                                } else null
                            )
                        }
                    }
                    linha = lerLinhaLimitada(reader, limits, "stop_times.txt")
                }
            }
        return resultado.mapValues { (_, paradas) ->
            paradas.sortedWith(compareBy<ParadaLinhaGtfs> { it.direcaoId ?: -1 }.thenBy { it.sequencia })
        }
    }

    private fun parseStops(
        zip: ZipFile,
        entry: ZipEntry,
        limits: GtfsLimits
    ): Map<String, ParadaBase> {
        val resultado = HashMap<String, ParadaBase>()
        zip.getInputStream(entry).contado(limits.maxStopsBytes, "stops.txt")
            .bufferedReader(Charsets.UTF_8).use { reader ->
                val primeira = lerLinhaLimitada(reader, limits, "stops.txt") ?: return emptyMap()
                val header = GtfsRoutesParser.splitCsv(primeira.trim('\uFEFF', '\r'))
                    .map { it.trim().lowercase() }
                validarCampos(header, limits, "stops.txt")
                val iId = header.indexOf("stop_id")
                val iName = header.indexOf("stop_name")
                val iLat = header.indexOf("stop_lat")
                val iLon = header.indexOf("stop_lon")
                if (iId < 0 || iName < 0 || iLat < 0 || iLon < 0) return emptyMap()
                var rows = 0
                var linha = lerLinhaLimitada(reader, limits, "stops.txt")
                while (linha != null) {
                    val campos = GtfsRoutesParser.splitCsv(linha)
                    rows++
                    if (rows > limits.maxStopsRows) excedeu("stops.txt excedeu o limite de linhas")
                    validarCampos(campos, limits, "stops.txt")
                    val id = campos.getOrNull(iId)?.trim().orEmpty()
                    val nome = campos.getOrNull(iName)?.trim().orEmpty()
                    val latitude = campos.getOrNull(iLat)?.trim()?.toDoubleOrNull()
                    val longitude = campos.getOrNull(iLon)?.trim()?.toDoubleOrNull()
                    if (id.isNotEmpty() && nome.isNotEmpty() && latitude != null && longitude != null) {
                        resultado[id] = ParadaBase(nome, latitude, longitude)
                    }
                    linha = lerLinhaLimitada(reader, limits, "stops.txt")
                }
            }
        return resultado
    }

    private fun parseFrequencias(
        zip: ZipFile,
        entry: ZipEntry,
        trips: Trips,
        limits: GtfsLimits
    ): Map<String, List<FaixaHorarioGtfs>> {
        val resultado = HashMap<String, MutableList<FaixaHorarioGtfs>>()
        zip.getInputStream(entry).contado(limits.maxFrequenciesBytes, "frequencies.txt")
            .bufferedReader(Charsets.UTF_8).use { reader ->
                val primeira = lerLinhaLimitada(reader, limits, "frequencies.txt") ?: return emptyMap()
                val header = GtfsRoutesParser.splitCsv(primeira.trim('\uFEFF', '\r'))
                    .map { it.trim().lowercase() }
                validarCampos(header, limits, "frequencies.txt")
                val iTrip = header.indexOf("trip_id")
                val iStart = header.indexOf("start_time")
                val iEnd = header.indexOf("end_time")
                val iHeadway = header.indexOf("headway_secs")
                if (iTrip < 0 || iStart < 0 || iEnd < 0 || iHeadway < 0) return emptyMap()
                var rows = 0
                var linha = lerLinhaLimitada(reader, limits, "frequencies.txt")
                while (linha != null) {
                    val campos = GtfsRoutesParser.splitCsv(linha)
                    rows++
                    if (rows > limits.maxFrequenciesRows) excedeu("frequencies.txt excedeu o limite de linhas")
                    validarCampos(campos, limits, "frequencies.txt")
                    val info = trips.porTripId[campos.getOrNull(iTrip)?.trim()]
                    val inicio = parseHorarioSegundos(campos.getOrNull(iStart))
                    val fim = parseHorarioSegundos(campos.getOrNull(iEnd))
                    val intervalo = campos.getOrNull(iHeadway)?.trim()?.toIntOrNull()
                    if (info != null && inicio != null && fim != null && intervalo != null && intervalo > 0) {
                        resultado.getOrPut(info.codigo) { ArrayList() } += FaixaHorarioGtfs(
                            direcaoId = info.direcaoId,
                            destino = info.destino,
                            inicioSegundos = inicio,
                            fimSegundos = fim,
                            intervaloSegundos = intervalo
                        )
                    }
                    linha = lerLinhaLimitada(reader, limits, "frequencies.txt")
                }
            }
        return resultado.mapValues { (_, faixas) ->
            faixas.distinct().sortedWith(compareBy<FaixaHorarioGtfs> { it.direcaoId ?: -1 }.thenBy { it.inicioSegundos })
        }
    }

    private fun parseHorarioSegundos(valor: String?): Int? {
        val partes = valor?.trim()?.split(':') ?: return null
        if (partes.size != 3) return null
        val horas = partes[0].toIntOrNull() ?: return null
        val minutos = partes[1].toIntOrNull() ?: return null
        val segundos = partes[2].toIntOrNull() ?: return null
        if (horas !in 0..47 || minutos !in 0..59 || segundos !in 0..59) return null
        return horas * 3600 + minutos * 60 + segundos
    }

    private inline fun percorrerShapes(
        reader: BufferedReader,
        shapeIds: Set<String>,
        limits: GtfsLimits,
        aceitar: (String, Int, Double, Double) -> Unit
    ) {
        val primeiraLinha = lerLinhaLimitada(reader, limits, "shapes.txt") ?: return
        val header = GtfsRoutesParser.splitCsv(primeiraLinha.trim('\uFEFF', '\r'))
            .map { it.trim().lowercase() }
        validarCampos(header, limits, "shapes.txt")
        val iId = header.indexOf("shape_id")
        val iLat = header.indexOf("shape_pt_lat")
        val iLon = header.indexOf("shape_pt_lon")
        val iSeq = header.indexOf("shape_pt_sequence")
        if (iId < 0 || iLat < 0 || iLon < 0) return

        var rows = 0
        var linha = lerLinhaLimitada(reader, limits, "shapes.txt")
        while (linha != null) {
            val colunas = GtfsRoutesParser.splitCsv(linha.trim('\r'))
            rows++
            if (rows > limits.maxShapesRows) excedeu("shapes.txt excedeu o limite de linhas")
            validarCampos(colunas, limits, "shapes.txt")
            val shapeId = colunas.getOrNull(iId)?.trim()
            if (shapeId != null && shapeId in shapeIds) {
                val latitude = colunas.getOrNull(iLat)?.trim()?.toDoubleOrNull()
                val longitude = colunas.getOrNull(iLon)?.trim()?.toDoubleOrNull()
                val sequencia = if (iSeq >= 0) {
                    colunas.getOrNull(iSeq)?.trim()?.toIntOrNull() ?: 0
                } else {
                    0
                }
                if (latitude != null && longitude != null) {
                    aceitar(shapeId, sequencia, latitude, longitude)
                }
            }
            linha = lerLinhaLimitada(reader, limits, "shapes.txt")
        }
    }

    private fun lerLinhaLimitada(
        reader: BufferedReader,
        limits: GtfsLimits,
        arquivo: String
    ): String? {
        val linha = StringBuilder(minOf(limits.maxLineChars, 256))
        while (true) {
            val caractere = reader.read()
            if (caractere < 0) return if (linha.isEmpty()) null else linha.toString()
            if (caractere == '\n'.code) return linha.toString()
            if (caractere != '\r'.code) {
                if (linha.length >= limits.maxLineChars) {
                    excedeu("$arquivo excedeu o limite de caracteres por linha")
                }
                linha.append(caractere.toChar())
            }
        }
    }

    private fun validarCampos(campos: List<String>, limits: GtfsLimits, arquivo: String) {
        if (campos.any { it.length > limits.maxFieldChars }) {
            excedeu("$arquivo excedeu o limite de caracteres por campo")
        }
    }

    private fun excedeu(mensagem: String): Nothing = throw GtfsBudgetExceeded(mensagem)

    private fun ZipFile.localizarEntradas(limits: GtfsLimits): Entradas {
        var routes: ZipEntry? = null
        var trips: ZipEntry? = null
        var shapes: ZipEntry? = null
        var stops: ZipEntry? = null
        var stopTimes: ZipEntry? = null
        var frequencies: ZipEntry? = null
        var total = 0
        val entries = entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            total++
            if (total > limits.maxZipEntries) excedeu("ZIP excedeu o limite de entradas")
            if (entry.isDirectory) continue
            when {
                entry.name.substringAfterLast('/').equals("routes.txt", true) -> {
                    if (routes != null) excedeu("ZIP contém routes.txt duplicado")
                    routes = entry
                }
                entry.name.substringAfterLast('/').equals("trips.txt", true) -> {
                    if (trips != null) excedeu("ZIP contém trips.txt duplicado")
                    trips = entry
                }
                entry.name.substringAfterLast('/').equals("shapes.txt", true) -> {
                    if (shapes != null) excedeu("ZIP contém shapes.txt duplicado")
                    shapes = entry
                }
                entry.name.substringAfterLast('/').equals("stops.txt", true) -> {
                    if (stops != null) excedeu("ZIP contém stops.txt duplicado")
                    stops = entry
                }
                entry.name.substringAfterLast('/').equals("stop_times.txt", true) -> {
                    if (stopTimes != null) excedeu("ZIP contém stop_times.txt duplicado")
                    stopTimes = entry
                }
                entry.name.substringAfterLast('/').equals("frequencies.txt", true) -> {
                    if (frequencies != null) excedeu("ZIP contém frequencies.txt duplicado")
                    frequencies = entry
                }
            }
        }
        return Entradas(
            routes ?: throw IOException("routes.txt não encontrado no GTFS"),
            trips ?: throw IOException("trips.txt não encontrado no GTFS"),
            shapes ?: throw IOException("shapes.txt não encontrado no GTFS"),
            stops,
            stopTimes,
            frequencies
        )
    }

    private class EstadoAmostragem(private val total: Int) {
        val pontos = ArrayList<Triple<Int, Double, Double>>(minOf(total, PONTOS_POR_TRACADO))
        private var indice = 0
        private var proximaAmostra = 0
        private var amostras = 0

        fun adicionar(sequencia: Int, latitude: Double, longitude: Double) {
            val limite = minOf(total, PONTOS_POR_TRACADO)
            if (indice == proximaAmostra && amostras < limite) {
                pontos += Triple(sequencia, latitude, longitude)
                amostras++
                if (amostras < limite) {
                    proximaAmostra = if (limite == 1) 0 else {
                        ((amostras.toLong() * (total - 1)) / (limite - 1)).toInt()
                    }
                }
            }
            indice++
        }
    }

    private fun montarTracados(
        routeIdParaCodigo: Map<String, String>,
        routeIdParaShapes: Map<String, Set<String>>,
        shapePontos: Map<String, List<Pair<Double, Double>>>
    ): Map<String, List<Pair<Double, Double>>> {
        val out = HashMap<String, List<Pair<Double, Double>>>()
        for ((routeId, codigo) in routeIdParaCodigo) {
            val pontos = routeIdParaShapes[routeId]
                ?.mapNotNull(shapePontos::get)
                ?.maxByOrNull { it.size }
                ?: continue
            if ((out[codigo]?.size ?: 0) < pontos.size) out[codigo] = pontos
        }
        return out
    }

    private fun InputStream.lerLimitado(max: Long, arquivo: String): ByteArray {
        val saida = ByteArrayOutputStream(minOf(max, 64 * 1024).toInt())
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val lidos = read(buffer)
            if (lidos < 0) break
            total += lidos
            if (total > max) excedeu("$arquivo excedeu o limite de bytes")
            saida.write(buffer, 0, lidos)
        }
        return saida.toByteArray()
    }

    private fun InputStream.contado(max: Long, arquivo: String): InputStream =
        object : InputStream() {
            var total = 0L

            override fun read(): Int {
                val valor = this@contado.read()
                if (valor >= 0) contabilizar(1)
                return valor
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                val lidos = this@contado.read(buffer, offset, length)
                if (lidos > 0) contabilizar(lidos.toLong())
                return lidos
            }

            override fun close() = this@contado.close()

            private fun contabilizar(delta: Long) {
                total += delta
                if (total > max) excedeu("$arquivo excedeu o limite de bytes")
            }
        }
}
