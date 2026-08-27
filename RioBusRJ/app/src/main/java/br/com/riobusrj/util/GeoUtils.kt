package br.com.riobusrj.util

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Geometria pura (testável em JVM) para calcular a DIREÇÃO de movimento a
 * partir de duas posições consecutivas do cache. SPPO e BRT fornecem o rumo
 * nativo; esta derivação existe para feeds que não publicam rumo.
 */
object GeoUtils {

    private const val RAIO_TERRA_M = 6_371_000.0

    /** Distância aproximada em metros (equiretangular — ótima p/ distâncias curtas). */
    fun distanciaMetros(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1) * cos(Math.toRadians((lat1 + lat2) / 2))
        return sqrt(dLat * dLat + dLon * dLon) * RAIO_TERRA_M
    }

    /** Rumo inicial (bearing) de (1)→(2) em graus 0–360 (0 = norte, 90 = leste). */
    fun rumoGraus(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val f1 = Math.toRadians(lat1)
        val f2 = Math.toRadians(lat2)
        val dLon = Math.toRadians(lon2 - lon1)
        val y = sin(dLon) * cos(f2)
        val x = cos(f1) * sin(f2) - sin(f1) * cos(f2) * cos(dLon)
        val graus = Math.toDegrees(atan2(y, x))
        return (((graus % 360) + 360) % 360).toFloat()
    }

    /**
     * Rumo apenas se o veículo se moveu de fato (≥ [minMetros]); senão null.
     * O limiar evita a seta "girando" com o ruído do GPS de um ônibus parado.
     */
    fun rumoSeMoveu(
        latAnt: Double, lonAnt: Double,
        latNova: Double, lonNova: Double,
        minMetros: Double = 15.0
    ): Float? {
        if (distanciaMetros(latAnt, lonAnt, latNova, lonNova) < minMetros) return null
        return rumoGraus(latAnt, lonAnt, latNova, lonNova)
    }
}
