package br.com.riobusrj.util

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Geometria pura (testável em JVM) para calcular a DIREÇÃO de movimento a
 * partir de duas posições consecutivas do cache. SPPO e BRT fornecem o rumo
 * nativo; o app usa esta derivação somente para o DETRO.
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

    /** Menor ângulo entre dois rumos, de 0 a 180. */
    fun diferencaDeRumo(a: Float, b: Float): Float {
        val d = abs(a - b) % 360f
        return if (d > 180f) 360f - d else d
    }

    /**
     * Rumo do BRT sem o ponto decimal: desde 12/10/2026 a fonte manda 76,6°
     * como 766. Acima de 360 dá para dividir por 10; de 0 a 360 o valor é
     * ambíguo (293 pode ser 29,3°) e só o deslocamento desempata — ver
     * [rumoBrtConferido].
     */
    fun rumoBrtInformado(valor: Double): Float? = when {
        valor.isNaN() || valor < 0.0 || valor >= 1000.0 -> null
        valor > 360.0 -> (valor / 10.0).toFloat()
        else -> valor.toFloat()
    }

    /**
     * Desempata o rumo do BRT entre o valor como veio e o valor dividido por
     * 10, pelo que estiver mais perto da referência: o deslocamento desde a
     * leitura anterior (andou ≥ [minMetros]) ou, parado, o rumo anterior. Sem
     * referência fica como veio. Se nem assim chega a 90° do deslocamento,
     * vale o deslocamento.
     */
    fun rumoBrtConferido(
        informado: Float?, rumoAnterior: Float?,
        latAnt: Double, lonAnt: Double,
        latNova: Double, lonNova: Double,
        minMetros: Double = 25.0
    ): Float? {
        if (informado == null) return null
        val real = rumoSeMoveu(latAnt, lonAnt, latNova, lonNova, minMetros)
        val referencia = real ?: rumoAnterior ?: return informado
        val decimo = informado / 10f
        val escolhido =
            if (diferencaDeRumo(decimo, referencia) < diferencaDeRumo(informado, referencia)) decimo else informado
        return if (real != null && diferencaDeRumo(escolhido, real) > 90f) real else escolhido
    }
}
