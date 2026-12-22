package br.com.riobusrj

import br.com.riobusrj.util.GeoUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GeoUtilsTest {

    // ~0.001° de latitude ≈ 111 m; de longitude no RJ ≈ 102 m

    @Test
    fun `rumo para norte e leste`() {
        assertEquals(0f, GeoUtils.rumoGraus(-22.91, -43.17, -22.909, -43.17), 1f)   // norte
        assertEquals(90f, GeoUtils.rumoGraus(-22.91, -43.17, -22.91, -43.169), 1f)  // leste
        assertEquals(180f, GeoUtils.rumoGraus(-22.91, -43.17, -22.911, -43.17), 1f) // sul
        assertEquals(270f, GeoUtils.rumoGraus(-22.91, -43.17, -22.91, -43.171), 1f) // oeste
    }

    @Test
    fun `distancia aproximada correta`() {
        val d = GeoUtils.distanciaMetros(-22.91, -43.17, -22.909, -43.17)
        assertEquals(111.0, d, 2.0)
    }

    @Test
    fun `onibus parado (ruido de GPS) nao gera rumo`() {
        // deslocamento de ~5 m — abaixo do limiar de 15 m
        assertNull(GeoUtils.rumoSeMoveu(-22.91, -43.17, -22.910045, -43.17))
        // deslocamento de ~111 m — gera rumo
        assertNotNull(GeoUtils.rumoSeMoveu(-22.91, -43.17, -22.909, -43.17))
    }

    @Test
    fun `rumo do BRT acima de 360 perdeu o ponto decimal`() {
        assertEquals(76.6f, GeoUtils.rumoBrtInformado(766.0)!!, 0.01f)
        assertEquals(267f, GeoUtils.rumoBrtInformado(267.0))
        assertEquals(null, GeoUtils.rumoBrtInformado(Double.NaN))
        assertEquals(null, GeoUtils.rumoBrtInformado(1295.0))
    }

    @Test
    fun `rumo do BRT ambiguo fica com o valor mais perto do deslocamento`() {
        // Andou ~110 m para o norte.
        val norte = { informado: Float -> GeoUtils.rumoBrtConferido(informado, null, -23.0, -43.3, -22.999, -43.3) }
        assertEquals(29.3f, norte(293f)!!, 0.01f) // era 29,3
        assertEquals(350f, norte(350f))           // 350 está mais perto do norte que 35
        assertEquals(18f, norte(180f)!!, 0.01f)   // era 18,0
        // Andou para o sul: nem 20 nem 2 chegam perto, vale o deslocamento.
        assertEquals(180f, GeoUtils.rumoBrtConferido(20f, null, -22.999, -43.3, -23.0, -43.3)!!, 1f)
    }

    @Test
    fun `rumo do BRT parado desempata pelo rumo anterior`() {
        assertEquals(29.3f, GeoUtils.rumoBrtConferido(293f, 30f, -23.0, -43.3, -23.0, -43.3)!!, 0.01f)
        assertEquals(293f, GeoUtils.rumoBrtConferido(293f, 280f, -23.0, -43.3, -23.0, -43.3))
        assertEquals(293f, GeoUtils.rumoBrtConferido(293f, null, -23.0, -43.3, -23.0, -43.3))
        assertEquals(null, GeoUtils.rumoBrtConferido(null, 30f, -23.0, -43.3, -22.999, -43.3))
    }
}
