package br.com.riobusrj.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class HorarioGtfsTest {
    @Test
    fun preserva_horas_gtfs_acima_de_vinte_e_quatro() {
        assertEquals("25:05", horarioGtfs(25 * 3_600 + 5 * 60))
    }
}
