package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import br.com.riobusrj.data.model.PontoGeografico
import br.com.riobusrj.data.model.Veiculo
import kotlin.math.cos

/**
 * Avenida norte–sul de mão dupla da linha 100 (SPPO): sentido 0 sobe (norte),
 * sentido 1 desce, 15 m a leste. Um ponto a cada 400 m, de 0 a 4 km.
 */
internal object AvenidaTeste {
    const val AGORA = 10_000_000L
    private const val LAT_BASE = -22.95
    private const val LON_BASE = -43.18
    private const val METRO_EM_GRAUS = 1.0 / 111_195.0

    fun lat(metrosAoNorte: Double) = LAT_BASE + metrosAoNorte * METRO_EM_GRAUS
    fun lon(metrosALeste: Double) = LON_BASE + metrosALeste * METRO_EM_GRAUS / cos(Math.toRadians(LAT_BASE))

    val subindo = (0..10).map { i ->
        ParadaLinhaGtfs("S$i", "Sobe $i", lat(i * 400.0), LON_BASE, i + 1, 0, "Centro", null)
    }
    val descendo = (0..10).map { i ->
        ParadaLinhaGtfs("D$i", "Desce $i", lat((10 - i) * 400.0), lon(15.0), i + 1, 1, "Barra", null)
    }
    val paradas = subindo + descendo
    val paradasPorLinha = mapOf(chaveParadas(Fonte.SPPO, "100") to paradas)

    /** Usuário na calçada, 40 m a oeste do ponto de 2 km (S5). */
    val usuario = PontoGeografico(lat(2_000.0), lon(-40.0))

    fun onibus(
        prefixo: String = "A1",
        metrosAoNorte: Double,
        rumo: Float?,
        velocidade: Double? = 20.0,
        metrosALeste: Double = 0.0,
        linha: String = "100",
        fonte: Fonte = Fonte.SPPO,
        idadeMs: Long = 0
    ) = Veiculo(
        prefixo = prefixo,
        latitude = lat(metrosAoNorte),
        longitude = lon(metrosALeste),
        velocidadeKmh = velocidade,
        timestampMs = AGORA - idadeMs,
        linhaCodigo = linha,
        fonte = fonte,
        direcaoGraus = rumo,
        recebidoEmMs = AGORA - idadeMs
    )
}
