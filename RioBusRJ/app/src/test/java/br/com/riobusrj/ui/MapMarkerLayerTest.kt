package br.com.riobusrj.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class MapMarkerLayerTest {
    @Test
    fun `projecoes novas com os mesmos valores sao equivalentes`() {
        val construtor = Class.forName("br.com.riobusrj.ui.ProjecaoMarcador")
            .getDeclaredConstructor(List::class.java, Double::class.javaObjectType, Float::class.javaObjectType)
            .apply { isAccessible = true }
        val trilhos = emptyList<Trilho>()

        assertEquals(construtor.newInstance(trilhos, 24.0, 90f), construtor.newInstance(trilhos, 24.0, 90f))
        assertNotEquals(construtor.newInstance(trilhos, 24.0, 90f), construtor.newInstance(trilhos, 24.0, 180f))
    }
}
