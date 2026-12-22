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
    val maxCalendarRows: Int = 100_000,
    val maxCalendarDatesRows: Int = 100_000,
    val maxFieldChars: Int = 256,
    val maxUniqueShapeIds: Int = 200_000,
    val maxRouteShapeRelations: Int = 500_000,
    val maxRoutesBytes: Long = 8L * 1024 * 1024,
    val maxTripsBytes: Long = 30L * 1024 * 1024,
    val maxShapesBytes: Long = 80L * 1024 * 1024,
    val maxStopsBytes: Long = 8L * 1024 * 1024,
    val maxStopTimesBytes: Long = 120L * 1024 * 1024,
    val maxFrequenciesBytes: Long = 8L * 1024 * 1024,
    val maxCalendarBytes: Long = 8L * 1024 * 1024,
    val maxCalendarDatesBytes: Long = 8L * 1024 * 1024,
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
        require(maxCalendarRows >= 0) { "maxCalendarRows não pode ser negativo" }
        require(maxCalendarDatesRows >= 0) { "maxCalendarDatesRows não pode ser negativo" }
        require(maxFieldChars >= 0) { "maxFieldChars não pode ser negativo" }
        require(maxUniqueShapeIds >= 0) { "maxUniqueShapeIds não pode ser negativo" }
        require(maxRouteShapeRelations >= 0) { "maxRouteShapeRelations não pode ser negativo" }
        require(maxRoutesBytes >= 0) { "maxRoutesBytes não pode ser negativo" }
        require(maxTripsBytes >= 0) { "maxTripsBytes não pode ser negativo" }
        require(maxShapesBytes >= 0) { "maxShapesBytes não pode ser negativo" }
        require(maxStopsBytes >= 0) { "maxStopsBytes não pode ser negativo" }
        require(maxStopTimesBytes >= 0) { "maxStopTimesBytes não pode ser negativo" }
        require(maxFrequenciesBytes >= 0) { "maxFrequenciesBytes não pode ser negativo" }
        require(maxCalendarBytes >= 0) { "maxCalendarBytes não pode ser negativo" }
        require(maxCalendarDatesBytes >= 0) { "maxCalendarDatesBytes não pode ser negativo" }
        require(maxLineChars >= 0) { "maxLineChars não pode ser negativo" }
    }
}

internal object GtfsArchiveParser {

    data class Resultado(
        val indice: Map<String, String>,
        val tracados: Map<String, List<Pair<Double, Double>>>,
        val paradas: Map<String, List<ParadaLinhaGtfs>> = emptyMap(),
        val frequencias: Map<String, List<FaixaHorarioGtfs>> = emptyMap(),
        val frequenciasPorServico: Map<String, List<FrequenciaGtfsPersistida>> = emptyMap(),
        val calendarios: Map<String, GtfsServiceCalendar> = emptyMap(),
        val excecoesCalendario: ExcecoesCalendarioGtfs = emptyMap(),
        /** route_id → código da linha; resolve linhas renumeradas (ver AliasesSppo). */
        val codigoPorRouteId: Map<String, String> = emptyMap(),
        /**
         * Código → `direction_id` → shape mais usado pelas viagens desse sentido.
         * [tracados] guarda só o maior shape da linha, que costuma ser um sentido só;
         * a volta muitas vezes passa por outras ruas.
         */
        val tracadosPorSentido: Map<String, Map<Int, List<Pair<Double, Double>>>> = emptyMap(),
        /** `feed_end_date` (YYYYMMDD) de feed_info.txt: até quando a prefeitura garante o feed. */
        val fimDeValidade: Int? = null
    )

    private data class Entradas(
        val routes: ZipEntry,
        val trips: ZipEntry,
        val shapes: ZipEntry,
        val stops: ZipEntry?,
        val stopTimes: ZipEntry?,
        val frequencies: ZipEntry?,
        val calendar: ZipEntry?,
        val calendarDates: ZipEntry?,
        val feedInfo: ZipEntry?
    )

    private data class Trips(
        val routeIdParaShapes: Map<String, Set<String>>,
        val shapeIds: Set<String>,
        val porTripId: Map<String, TripInfo> = emptyMap(),
        val representativos: Set<String> = emptySet(),
        /** route_id → `direction_id` → shape_id → quantas viagens o usam. */
        val viagensPorShape: Map<String, Map<Int, Map<String, Int>>> = emptyMap()
    )

    private data class TripInfo(
        val codigo: String,
        val direcaoId: Int?,
        val destino: String,
        val serviceId: String
    )

    private data class CalendarioParseado(
        val calendarios: Map<String, GtfsServiceCalendar> = emptyMap(),
        val excecoes: ExcecoesCalendarioGtfs = emptyMap(),
        val presente: Boolean = false,
        val valido: Boolean = true
    )

    private data class FrequenciasParseadas(
        val ativas: Map<String, List<FaixaHorarioGtfs>> = emptyMap(),
        val todas: Map<String, List<FrequenciaGtfsPersistida>> = emptyMap()
    )

    private data class ParadaBase(
        val nome: String,
        val latitude: Double,
        val longitude: Double
    )

    private class GtfsBudgetExceeded(message: String) : IOException(message)

    private const val PONTOS_POR_TRACADO = 120
    private const val MAX_FEED_INFO_BYTES = 64L * 1024

    fun parse(
        arquivo: File,
        limits: GtfsLimits = GtfsLimits(),
        dataReferencia: Int = GtfsDateUtil.hoje()
    ): Resultado = ZipFile(arquivo).use { zip ->
        val entries = zip.localizarEntradas(limits)
        val rotas = zip.getInputStream(entries.routes).use { input ->
            String(input.lerLimitado(limits.maxRoutesBytes, "routes.txt"), Charsets.UTF_8)
                .also { validarRotas(it, limits) }
                .let(GtfsRoutesParser::parse)
        }
        val indice = GtfsRoutesParser.indicePorCodigo(rotas)
        if (indice.isEmpty()) throw IOException("routes.txt vazio ou formato inesperado")

        val routeIdParaCodigo = rotas.associate { it.routeId to it.shortName.uppercase() }
        val calendario = lerCalendario(zip, entries, limits)
        val trips = try {
            zip.getInputStream(entries.trips).contado(limits.maxTripsBytes, "trips.txt")
                .bufferedReader(Charsets.UTF_8).use { reader ->
                    parseTrips(reader, routeIdParaCodigo, limits, calendario, dataReferencia)
                }
        } catch (erro: IOException) {
            if (erro is GtfsBudgetExceeded) throw erro
            Trips(emptyMap(), emptySet())
        }

        val (tracados, tracadosPorSentido) = try {
            if (trips.routeIdParaShapes.isEmpty()) {
                emptyMap<String, List<Pair<Double, Double>>>() to emptyMap()
            } else {
                val shapePontos = parseShapes(zip, entries.shapes, trips.shapeIds, limits)
                montarTracados(routeIdParaCodigo, trips.routeIdParaShapes, shapePontos) to
                    montarTracadosPorSentido(routeIdParaCodigo, trips.viagensPorShape, shapePontos)
            }
        } catch (erro: IOException) {
            if (erro is GtfsBudgetExceeded) throw erro
            // Os nomes das linhas continuam válidos mesmo quando a geometria é rejeitada.
            emptyMap<String, List<Pair<Double, Double>>>() to emptyMap()
        }

        val paradas = if (entries.stops != null && entries.stopTimes != null && trips.representativos.isNotEmpty()) {
            runCatching { parseParadas(zip, entries.stops, entries.stopTimes, trips, limits) }
                .getOrElse { erro -> if (erro is GtfsBudgetExceeded) throw erro else emptyMap() }
        } else {
            emptyMap()
        }
        val frequenciasParseadas = if (entries.frequencies != null && trips.porTripId.isNotEmpty()) {
            runCatching {
                parseFrequencias(zip, entries.frequencies, trips, limits, calendario, dataReferencia)
            }.getOrElse { erro ->
                if (erro is GtfsBudgetExceeded) throw erro
                FrequenciasParseadas()
            }
        } else {
            FrequenciasParseadas()
        }

        Resultado(
            indice = indice,
            tracados = tracados,
            paradas = paradas,
            frequencias = frequenciasParseadas.ativas,
            frequenciasPorServico = if (calendario.valido) frequenciasParseadas.todas else emptyMap(),
            calendarios = if (calendario.valido) calendario.calendarios else emptyMap(),
            excecoesCalendario = if (calendario.valido) calendario.excecoes else emptyMap(),
            codigoPorRouteId = routeIdParaCodigo,
            tracadosPorSentido = tracadosPorSentido,
            fimDeValidade = lerFimDeValidade(zip, entries.feedInfo)
        )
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

    /** Opcional no GTFS e só informativo: ilegível ou sem a data vale o mesmo que ausente. */
    private fun lerFimDeValidade(zip: ZipFile, entrada: ZipEntry?): Int? {
        if (entrada == null) return null
        return try {
            val linhas = zip.getInputStream(entrada)
                .use { String(it.lerLimitado(MAX_FEED_INFO_BYTES, "feed_info.txt"), Charsets.UTF_8) }
                .lineSequence()
                .map { it.trim('\uFEFF', '\r') }
                .filter { it.isNotBlank() }
                .map(GtfsRoutesParser::splitCsv)
                .toList()
            val coluna = linhas.firstOrNull().orEmpty().map { it.trim().lowercase() }.indexOf("feed_end_date")
            if (coluna < 0) null else linhas.drop(1).mapNotNull { GtfsDateUtil.parse(it.getOrNull(coluna)) }.maxOrNull()
        } catch (_: IOException) {
            null
        }
    }

    private fun lerCalendario(
        zip: ZipFile,
        entradas: Entradas,
        limits: GtfsLimits
    ): CalendarioParseado {
        if (entradas.calendar == null && entradas.calendarDates == null) {
            return CalendarioParseado()
        }
        return try {
            val calendarios = entradas.calendar?.let {
                zip.getInputStream(it).use { input ->
                    parseCalendar(
                        String(input.lerLimitado(limits.maxCalendarBytes, "calendar.txt"), Charsets.UTF_8),
                        limits
                    )
                }
            }.orEmpty()
            val excecoes = entradas.calendarDates?.let {
                zip.getInputStream(it).use { input ->
                    parseCalendarDates(
                        String(input.lerLimitado(limits.maxCalendarDatesBytes, "calendar_dates.txt"), Charsets.UTF_8),
                        limits
                    )
                }
            }.orEmpty()
            CalendarioParseado(calendarios, excecoes, presente = true, valido = true)
        } catch (erro: IOException) {
            if (erro is GtfsBudgetExceeded) throw erro
            CalendarioParseado(presente = true, valido = false)
        }
    }

    private fun parseCalendar(conteudo: String, limits: GtfsLimits): Map<String, GtfsServiceCalendar> {
        val linhas = conteudo.lineSequence().iterator()
        if (!linhas.hasNext()) throw IOException("calendar.txt vazio")
        val header = GtfsRoutesParser.splitCsv(linhas.next().trim('\uFEFF', '\r'))
            .map { it.trim().lowercase() }
        validarCampos(header, limits, "calendar.txt")
        val indices = listOf(
            "service_id", "monday", "tuesday", "wednesday", "thursday", "friday",
            "saturday", "sunday", "start_date", "end_date"
        ).map { campo -> header.indexOf(campo).also { if (it < 0) throw IOException("calendar.txt sem $campo") } }
        val resultado = LinkedHashMap<String, GtfsServiceCalendar>()
        var rows = 0
        while (linhas.hasNext()) {
            val linha = linhas.next().trim('\r')
            if (linha.isBlank()) continue
            val campos = GtfsRoutesParser.splitCsv(linha)
            rows++
            if (rows > limits.maxCalendarRows) excedeu("calendar.txt excedeu o limite de linhas")
            validarCampos(campos, limits, "calendar.txt")
            val serviceId = campos.getOrNull(indices[0])?.trim().orEmpty()
            val inicio = GtfsDateUtil.parse(campos.getOrNull(indices[8]))
            val fim = GtfsDateUtil.parse(campos.getOrNull(indices[9]))
            if (serviceId.isBlank() || inicio == null || fim == null || inicio > fim) {
                throw IOException("calendar.txt contém serviço ou data inválida")
            }
            if (resultado.containsKey(serviceId)) throw IOException("calendar.txt contém service_id duplicado")
            val marcadores = (0..6).map { dia -> campos.getOrNull(indices[1 + dia])?.trim() }
            if (marcadores.any { it != "0" && it != "1" }) {
                throw IOException("calendar.txt contém indicador semanal inválido")
            }
            val dias = marcadores.mapIndexedNotNull { dia, ativo -> if (ativo == "1") dia else null }.toSet()
            resultado[serviceId] = GtfsServiceCalendar(serviceId, inicio, fim, dias)
        }
        return resultado
    }

    private fun parseCalendarDates(conteudo: String, limits: GtfsLimits): ExcecoesCalendarioGtfs {
        val linhas = conteudo.lineSequence().iterator()
        if (!linhas.hasNext()) throw IOException("calendar_dates.txt vazio")
        val header = GtfsRoutesParser.splitCsv(linhas.next().trim('\uFEFF', '\r'))
            .map { it.trim().lowercase() }
        validarCampos(header, limits, "calendar_dates.txt")
        val iService = header.indexOf("service_id").also {
            if (it < 0) throw IOException("calendar_dates.txt sem service_id")
        }
        val iDate = header.indexOf("date").also {
            if (it < 0) throw IOException("calendar_dates.txt sem date")
        }
        val iType = header.indexOf("exception_type").also {
            if (it < 0) throw IOException("calendar_dates.txt sem exception_type")
        }
        val resultado = HashMap<String, MutableMap<Int, Int>>()
        var rows = 0
        while (linhas.hasNext()) {
            val linha = linhas.next().trim('\r')
            if (linha.isBlank()) continue
            val campos = GtfsRoutesParser.splitCsv(linha)
            rows++
            if (rows > limits.maxCalendarDatesRows) excedeu("calendar_dates.txt excedeu o limite de linhas")
            validarCampos(campos, limits, "calendar_dates.txt")
            val serviceId = campos.getOrNull(iService)?.trim().orEmpty()
            val data = GtfsDateUtil.parse(campos.getOrNull(iDate))
            val tipo = campos.getOrNull(iType)?.trim()?.toIntOrNull()
            if (serviceId.isBlank() || data == null || tipo == null || tipo !in 1..2) {
                throw IOException("calendar_dates.txt contém exceção inválida")
            }
            val porData = resultado.getOrPut(serviceId) { HashMap() }
            if (porData.put(data, tipo) != null) throw IOException("calendar_dates.txt contém exceção duplicada")
        }
        return resultado
    }

    private fun servicoAtivo(calendario: CalendarioParseado, serviceId: String, data: Int): Boolean {
        if (!calendario.valido) return true
        return servicoGtfsAtivo(
            serviceId = serviceId,
            data = data,
            calendarios = calendario.calendarios,
            excecoes = calendario.excecoes,
            filtrar = calendario.presente
        )
    }

    private fun parseTrips(
        reader: BufferedReader,
        routeIdParaCodigo: Map<String, String>,
        limits: GtfsLimits,
        calendario: CalendarioParseado,
        dataReferencia: Int
    ): Trips {
        val primeira = lerLinhaLimitada(reader, limits, "trips.txt") ?: return Trips(emptyMap(), emptySet())
        val header = GtfsRoutesParser.splitCsv(primeira.trim('\uFEFF'))
            .map { it.trim().lowercase() }
        validarCampos(header, limits, "trips.txt")
        val iRoute = header.indexOf("route_id")
        val iShape = header.indexOf("shape_id")
        if (iRoute < 0) {
            // O orçamento da entrada continua valendo mesmo sem um cabeçalho utilizável.
            while (lerLinhaLimitada(reader, limits, "trips.txt") != null) {
                // Consome a entrada sem interpretar os registros.
            }
            return Trips(emptyMap(), emptySet())
        }
        val iTrip = header.indexOf("trip_id")
        val iDirecao = header.indexOf("direction_id")
        val iDestino = header.indexOf("trip_headsign")
        val iService = header.indexOf("service_id")

        val routeIdParaShapes = HashMap<String, MutableSet<String>>()
        val shapeIds = HashSet<String>()
        val porTripId = HashMap<String, TripInfo>()
        val representativoAtivo = LinkedHashMap<String, String>()
        // Linhas sem serviço na data do download (ex.: só aos domingos) ainda precisam de paradas;
        // sem esse fallback o guia ficaria vazio até o próximo download do feed.
        val representativoQualquer = LinkedHashMap<String, String>()
        val viagensPorShape = HashMap<String, HashMap<Int, HashMap<String, Int>>>()
        var rows = 0
        var relations = 0
        while (true) {
            val linha = lerLinhaLimitada(reader, limits, "trips.txt") ?: break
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
                val direcao = if (iDirecao >= 0) colunas.getOrNull(iDirecao)?.trim()?.toIntOrNull() else null
                if (direcao == 0 || direcao == 1) {
                    // Cresce no máximo como as relações rota-shape, já limitadas acima.
                    val contagem = viagensPorShape.getOrPut(routeId) { HashMap() }.getOrPut(direcao) { HashMap() }
                    contagem[shapeId] = (contagem[shapeId] ?: 0) + 1
                }
            }
            val tripId = if (iTrip >= 0) colunas.getOrNull(iTrip)?.trim().orEmpty() else ""
            val codigo = routeIdParaCodigo[routeId]
            if (tripId.isNotEmpty() && codigo != null) {
                val direcaoId = if (iDirecao >= 0) colunas.getOrNull(iDirecao)?.trim()?.toIntOrNull() else null
                val destino = if (iDestino >= 0) colunas.getOrNull(iDestino)?.trim().orEmpty() else ""
                val serviceId = if (iService >= 0) colunas.getOrNull(iService)?.trim().orEmpty() else ""
                porTripId[tripId] = TripInfo(codigo, direcaoId, destino, serviceId)
                val sentido = "$codigo:${direcaoId ?: -1}"
                representativoQualquer.putIfAbsent(sentido, tripId)
                if (servicoAtivo(calendario, serviceId, dataReferencia)) {
                    representativoAtivo.putIfAbsent(sentido, tripId)
                }
            }
        }
        val representativos = representativoQualquer.mapTo(HashSet()) { (sentido, tripId) ->
            representativoAtivo[sentido] ?: tripId
        }
        return Trips(routeIdParaShapes, shapeIds, porTripId, representativos, viagensPorShape)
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
        limits: GtfsLimits,
        calendario: CalendarioParseado,
        dataReferencia: Int
    ): FrequenciasParseadas {
        val ativas = HashMap<String, MutableList<FaixaHorarioGtfs>>()
        val todas = HashMap<String, MutableList<FrequenciaGtfsPersistida>>()
        zip.getInputStream(entry).contado(limits.maxFrequenciesBytes, "frequencies.txt")
            .bufferedReader(Charsets.UTF_8).use { reader ->
                val primeira = lerLinhaLimitada(reader, limits, "frequencies.txt") ?: return FrequenciasParseadas()
                val header = GtfsRoutesParser.splitCsv(primeira.trim('\uFEFF', '\r'))
                    .map { it.trim().lowercase() }
                validarCampos(header, limits, "frequencies.txt")
                val iTrip = header.indexOf("trip_id")
                val iStart = header.indexOf("start_time")
                val iEnd = header.indexOf("end_time")
                val iHeadway = header.indexOf("headway_secs")
                if (iTrip < 0 || iStart < 0 || iEnd < 0 || iHeadway < 0) return FrequenciasParseadas()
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
                        val faixa = FaixaHorarioGtfs(
                            direcaoId = info.direcaoId,
                            destino = info.destino,
                            inicioSegundos = inicio,
                            fimSegundos = fim,
                            intervaloSegundos = intervalo
                        )
                        todas.getOrPut(info.codigo) { ArrayList() } +=
                            FrequenciaGtfsPersistida(info.serviceId, faixa)
                        if (servicoAtivo(calendario, info.serviceId, dataReferencia)) {
                            ativas.getOrPut(info.codigo) { ArrayList() } += faixa
                        }
                    }
                    linha = lerLinhaLimitada(reader, limits, "frequencies.txt")
                }
            }
        return FrequenciasParseadas(
            ativas = ativas.mapValues { (_, faixas) ->
                faixas.distinct().sortedWith(compareBy<FaixaHorarioGtfs> { it.direcaoId ?: -1 }.thenBy { it.inicioSegundos })
            },
            todas = todas.mapValues { (_, faixas) ->
                faixas.distinct().sortedWith(compareBy<FrequenciaGtfsPersistida> { it.faixa.direcaoId ?: -1 }
                    .thenBy { it.faixa.inicioSegundos }
                    .thenBy { it.serviceId })
            }
        )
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
            if (caractere == '\r'.code) {
                reader.mark(1)
                if (reader.read() != '\n'.code) reader.reset()
                return linha.toString()
            }
            if (linha.length >= limits.maxLineChars) {
                excedeu("$arquivo excedeu o limite de caracteres por linha")
            }
            linha.append(caractere.toChar())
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
        var calendar: ZipEntry? = null
        var calendarDates: ZipEntry? = null
        var feedInfo: ZipEntry? = null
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
                entry.name.substringAfterLast('/').equals("calendar.txt", true) -> {
                    if (calendar != null) excedeu("ZIP contém calendar.txt duplicado")
                    calendar = entry
                }
                entry.name.substringAfterLast('/').equals("calendar_dates.txt", true) -> {
                    if (calendarDates != null) excedeu("ZIP contém calendar_dates.txt duplicado")
                    calendarDates = entry
                }
                entry.name.substringAfterLast('/').equals("feed_info.txt", true) -> feedInfo = feedInfo ?: entry
            }
        }
        return Entradas(
            routes ?: throw IOException("routes.txt não encontrado no GTFS"),
            trips ?: throw IOException("trips.txt não encontrado no GTFS"),
            shapes ?: throw IOException("shapes.txt não encontrado no GTFS"),
            stops,
            stopTimes,
            frequencies,
            calendar,
            calendarDates,
            feedInfo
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

    /**
     * Por sentido, o shape com mais viagens (empate: o de mais pontos). O mais usado
     * é o percurso normal; o maior pode ser uma variante longa. Rotas com o mesmo
     * código (renumeradas) somam as viagens.
     */
    private fun montarTracadosPorSentido(
        routeIdParaCodigo: Map<String, String>,
        viagensPorShape: Map<String, Map<Int, Map<String, Int>>>,
        shapePontos: Map<String, List<Pair<Double, Double>>>
    ): Map<String, Map<Int, List<Pair<Double, Double>>>> {
        val somadas = HashMap<String, HashMap<Int, HashMap<String, Int>>>()
        for ((routeId, porDirecao) in viagensPorShape) {
            val codigo = routeIdParaCodigo[routeId] ?: continue
            for ((direcao, porShape) in porDirecao) {
                val destino = somadas.getOrPut(codigo) { HashMap() }.getOrPut(direcao) { HashMap() }
                porShape.forEach { (shapeId, viagens) -> destino[shapeId] = (destino[shapeId] ?: 0) + viagens }
            }
        }
        val out = HashMap<String, Map<Int, List<Pair<Double, Double>>>>()
        for ((codigo, porDirecao) in somadas) {
            val sentidos = porDirecao.mapNotNull { (direcao, porShape) ->
                porShape.entries
                    .mapNotNull { (shapeId, viagens) -> shapePontos[shapeId]?.takeIf { it.size >= 2 }?.let { Triple(viagens, it.size, it) } }
                    .maxWithOrNull(compareBy<Triple<Int, Int, List<Pair<Double, Double>>>> { it.first }.thenBy { it.second })
                    ?.let { direcao to it.third }
            }.toMap()
            if (sentidos.isNotEmpty()) out[codigo] = sentidos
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
