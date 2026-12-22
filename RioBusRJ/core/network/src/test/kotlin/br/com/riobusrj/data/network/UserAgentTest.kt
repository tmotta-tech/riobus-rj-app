package br.com.riobusrj.data.network

import org.junit.Assert.assertEquals
import org.junit.Test

class UserAgentTest {

    @Test
    fun `worker recebe a versao real do app`() {
        assertEquals("RioBusRJ/2.1.12 (Android)", userAgent("riobus.exemplo.dev", "riobus.exemplo.dev", "2.1.12"))
    }

    @Test
    fun `outras origens seguem com o texto generico`() {
        assertEquals("RioBusRJ/1.0 (Android)", userAgent("its.exemplo.gov.br", "riobus.exemplo.dev", "2.1.12"))
    }

    @Test
    fun `sem versao informada fica como antes`() {
        assertEquals("RioBusRJ/1.0 (Android)", userAgent("riobus.exemplo.dev", "riobus.exemplo.dev", null))
    }
}
