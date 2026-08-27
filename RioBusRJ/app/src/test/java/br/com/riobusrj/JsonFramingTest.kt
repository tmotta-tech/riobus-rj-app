package br.com.riobusrj

import br.com.riobusrj.data.network.JsonFraming
import org.junit.Assert.assertEquals
import org.junit.Test

class JsonFramingTest {

    @Test
    fun `extract recovers object inside unclosed outer prefix`() {
        assertEquals(
            "{\"veiculos\":[]}",
            JsonFraming.extract("warn [broken {\"veiculos\":[]}")
        )
    }

    @Test
    fun `extract recovers admissible array inside unclosed outer prefix`() {
        assertEquals(
            "[{\"id\":1}]",
            JsonFraming.extract("{broken [{\"id\":1}]")
        )
    }

    @Test(timeout = 1_000)
    fun `extract handles long unmatched prefix in bounded time`() {
        assertEquals("[]", JsonFraming.extract("[".repeat(50_000)))
    }

    @Test
    fun `extract keeps delimiters inside strings`() {
        assertEquals(
            "{\"texto\":\"[x] {y}\"}",
            JsonFraming.extract("warn {\"texto\":\"[x] {y}\"} fim")
        )
    }

    @Test
    fun `extract keeps escaped quotes inside strings`() {
        assertEquals(
            """{"texto":"aspas \" [nao fecha]"}""",
            JsonFraming.extract("""warn {"texto":"aspas \" [nao fecha]"} fim""")
        )
    }

    @Test
    fun `extract skips invalid balanced candidate before payload`() {
        assertEquals(
            "[{\"id\":1}]",
            JsonFraming.extract("Warning: [System.Int32] [{\"id\":1}]")
        )
    }

    @Test
    fun `extract skips valid primitive array before object payload`() {
        assertEquals(
            "{\"ok\":true}",
            JsonFraming.extract("[1] {\"ok\":true}")
        )
    }

    @Test
    fun `extract accepts array whose first value is an array`() {
        assertEquals(
            "[[{\"id\":1}]]",
            JsonFraming.extract("[[{\"id\":1}]]")
        )
    }
}
