package br.com.riobusrj.data.model

/** Origem de uma geometria desenhada no mapa. */
public enum class TracadoFonte {
    GTFS,
    DETRO
}

/** Proveniência da geometria; DETRO oficial e reconstruído nunca são equivalentes. */
public enum class TracadoProveniencia {
    DETRO_OFICIAL,
    RECONSTRUIDO_APROXIMADO,
    GTFS_OFICIAL
}

public enum class TracadoFrescor {
    FRESH,
    STALE,
    UNKNOWN
}

/** Ponto normalizado; latitude vem antes de longitude em todo o app. */
public data class PontoGeografico(
    val latitude: Double,
    val longitude: Double
)

/** Identidade que permite auditar uma geometria DETRO sem expor credenciais. */
public data class OrigemTracado(
    val fonte: TracadoFonte,
    val idEmpresa: Int? = null,
    val idInterno: Long? = null
)

/** Um sentido/trecho independente. Ida e volta nunca devem ser concatenadas. */
public data class SegmentoTracado(
    val origem: OrigemTracado,
    val sentido: String,
    val pontos: List<PontoGeografico>,
    val frescor: TracadoFrescor = TracadoFrescor.UNKNOWN,
    val observadoEmMs: Long? = null,
    val proveniencia: TracadoProveniencia = TracadoProveniencia.DETRO_OFICIAL
)

/** Geometrias devolvidas pelo contrato de rotas DETRO do Worker. */
public data class TracadoLinha(
    val idEmpresa: Int,
    val idInterno: Long,
    val codigoComercial: String,
    val segmentos: List<SegmentoTracado>,
    val proveniencia: TracadoProveniencia = TracadoProveniencia.DETRO_OFICIAL
)
