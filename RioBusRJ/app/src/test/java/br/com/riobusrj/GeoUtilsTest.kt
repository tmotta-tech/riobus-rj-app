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
}
