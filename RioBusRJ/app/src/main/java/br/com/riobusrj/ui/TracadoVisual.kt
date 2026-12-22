package br.com.riobusrj.ui

import br.com.riobusrj.data.model.SegmentoTracado
import br.com.riobusrj.data.model.TracadoProveniencia

/** Estilo deliberadamente diferente para uma geometria que não é oficial. */
internal enum class EstiloVisualTracado {
    SOLIDO,
    TRACEJADO
}

internal fun TracadoProveniencia.estiloVisual(): EstiloVisualTracado = when (this) {
    TracadoProveniencia.RECONSTRUIDO_APROXIMADO -> EstiloVisualTracado.TRACEJADO
    TracadoProveniencia.DETRO_OFICIAL,
    TracadoProveniencia.GTFS_OFICIAL -> EstiloVisualTracado.SOLIDO
}

/** Reconstruído vence no rótulo quando uma seleção mistura origens. */
internal fun provenienciaDoTracado(segmentos: List<SegmentoTracado>): TracadoProveniencia? =
    segmentos.map(SegmentoTracado::proveniencia).distinct().let { origens ->
        when {
            origens.isEmpty() -> null
            TracadoProveniencia.RECONSTRUIDO_APROXIMADO in origens ->
                TracadoProveniencia.RECONSTRUIDO_APROXIMADO
            else -> origens.first()
        }
    }
