package br.com.riobusrj

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.repository.VeiculosRepository
import br.com.riobusrj.data.source.BrtParser
import br.com.riobusrj.data.source.SppoParser
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.time.Instant
import java.util.Collections

/** Caminho direto pela API ITS, que substitui a `/gps/sppo` e a `/gps/brt` (desligadas até 30/11/2026). */
class ItsDiretoTest {

    private val agora = Instant.parse("2026-11-07T15:00:30Z").toEpochMilli()

    private fun item(
        id: String = "A1",
        servico: String = "361",
        sentido: String = "ida",
        datetime: String = "2026-11-07T15:00:10Z",
        latitude: Double = -22.9,
        direcao: Double = 90.0
    ) = """{"id_veiculo":"$id","servico":"$servico","sentido":"$sentido","latitude":$latitude,
        "longitude":-43.2,"velocidade":30,"direcao":$direcao,"datetime":"$datetime"}"""

    private fun corpo(vararg itens: String) = """{"minuto_utc":"x","data":[${itens.joinToString(",")}],"next_cursor":null}"""

    @Test
    fun `onibus da ITS ficam com a posicao mais nova entre os minutos`() {
        val anterior = corpo(item(datetime = "2026-11-07T14:59:40Z", latitude = -22.8))
        val corrente = corpo(item(datetime = "2026-11-07T15:00:10Z", latitude = -22.7), item(id = "B2", servico = "100"))
        val veiculos = SppoParser.parseItsVeiculos(listOf(anterior, corrente), setOf("361"), agora)!!
        assertEquals(listOf("A1"), veiculos.map { it.prefixo })
        assertEquals(-22.7, veiculos.single().latitude, 1e-9)
        assertEquals("ida", veiculos.single().sentido)
        assertEquals(Fonte.SPPO, veiculos.single().fonte)
    }

    @Test
    fun `um onibus atrasado nao apaga a linha e sai marcado`() {
        val veiculos = SppoParser.parseItsVeiculos(
            listOf(corpo(item(datetime = "2026-11-07T14:50:00Z"))), setOf("361"), agora
        )!!
        assertEquals(1, veiculos.size)
        assertTrue(veiculos.single().sinalAtrasado)
    }

    @Test
    fun `relogio adiantado e formato desconhecido`() {
        val futuro = SppoParser.parseItsVeiculos(listOf(corpo(item(datetime = "2026-11-07T18:00:00Z"))), setOf("361"), agora)!!
        assertTrue(futuro.isEmpty())
        assertNull(SppoParser.parseItsVeiculos(listOf("<html>", "[]"), setOf("361"), agora))
    }

    @Test
    fun `brt da ITS tira linha zero, frota parada e corrige o rumo`() {
        val raw = corpo(
            item(id = "C1", servico = "51", direcao = 766.0),
            item(id = "ZERO", servico = "0"),
            item(id = "PARADO", servico = "51", datetime = "2026-11-07T14:40:00Z")
        )
        val veiculos = BrtParser.parseItsVeiculos(listOf(raw), emptySet(), agora)!!
        assertEquals(listOf("C1"), veiculos.map { it.prefixo })
        assertEquals(Fonte.BRT, veiculos.single().fonte)
        assertEquals(76.6f, veiculos.single().direcaoGraus!!, 0.01f)
    }

    @Test
    fun `minutos consultados respeitam os 20 primeiros segundos`() {
        val minuto = Instant.parse("2026-11-07T15:00:00Z").toEpochMilli()
        assertEquals(listOf(minuto, minuto - 60_000), VeiculosRepository.minutosIts(minuto + 25_000))
        assertEquals(listOf(minuto - 60_000, minuto - 120_000), VeiculosRepository.minutosIts(minuto + 5_000))
        assertEquals("2026-11-07T15:00:00Z", VeiculosRepository.minutoUtc(minuto))
    }

    private class Falso(val responder: (okhttp3.Request) -> Pair<Int, String>) : Interceptor {
        val urls: MutableList<String> = Collections.synchronizedList(mutableListOf())
        override fun intercept(chain: Interceptor.Chain): Response {
            val pedido = chain.request()
            urls += pedido.url.toString()
            val (codigo, texto) = responder(pedido)
            return Response.Builder().request(pedido).protocol(Protocol.HTTP_1_1).code(codigo).message("x")
                .body(texto.toResponseBody("application/json".toMediaType())).build()
        }
    }

    private fun repo(falso: Falso, relogio: () -> Long = { agora }) =
        VeiculosRepository(OkHttpClient.Builder().addInterceptor(falso).build(), relogio)

    @Test
    fun `onibus direto chama a ITS por linha e minuto, no maximo 6 linhas`() = runBlocking {
        val falso = Falso { pedido ->
            200 to corpo(item(id = "X" + pedido.url.queryParameter("servico"), servico = pedido.url.queryParameter("servico")!!))
        }
        val linhas = (1..8).map { "L$it" }.toSet()
        val veiculos = repo(falso).buscarSppo(linhas)
        assertEquals(12, falso.urls.size)
        assertEquals(6, veiculos.size)
        assertTrue(falso.urls.all { it.startsWith("https://its.mobilidade.rio/v1/geolocalizacao/veiculos?") })
        assertTrue(falso.urls.all { "modo=onibus" in it && ("minuto_utc=2026-11-07T15%3A00%3A00Z" in it || "minuto_utc=2026-11-07T14%3A59%3A00Z" in it) })
    }

    @Test
    fun `mesma consulta em menos de 30 s nao sai de novo`() = runBlocking {
        var instante = agora
        val falso = Falso { 200 to corpo(item()) }
        val repo = repo(falso) { instante }
        repo.buscarSppo(setOf("361"))
        instante += 20_000
        repo.buscarSppo(setOf("361"))
        assertEquals(2, falso.urls.size)
        instante += 11_000
        repo.buscarSppo(setOf("361"))
        assertEquals(4, falso.urls.size)
    }

    @Test
    fun `um minuto que falha nao derruba o outro, todos falhando e erro`() = runBlocking {
        val meio = Falso { pedido -> if ("15%3A00" in pedido.url.toString()) 503 to "" else 200 to corpo(item()) }
        assertEquals(1, repo(meio).buscarSppo(setOf("361")).size)
        try {
            repo(Falso { 503 to "" }).buscarSppo(setOf("361"))
            fail("deveria falhar")
        } catch (_: IOException) {
        }
    }

    @Test
    fun `brt inteiro e uma chamada so, com linha sao duas`() = runBlocking {
        val todos = Falso { 200 to corpo(item(id = "C1", servico = "51")) }
        assertEquals(1, repo(todos).buscarBrt(null).size)
        assertEquals(1, todos.urls.size)
        assertTrue("modo=brt" in todos.urls.single() && "servico" !in todos.urls.single())
        val uma = Falso { 200 to corpo(item(id = "C1", servico = "51"), item(id = "C2", servico = "60")) }
        assertEquals(listOf("C1"), repo(uma).buscarBrt("51").map { it.prefixo })
        assertEquals(2, uma.urls.size)
    }

    @Test
    fun `mais de seis linhas revezam entre rodadas e falha individual marca cobertura parcial`() = runBlocking {
        var instante = agora
        val falso = Falso { pedido ->
            val servico = pedido.url.queryParameter("servico")!!
            if (servico == "L2") 500 to ""
            else 200 to corpo(item(id = "X$servico", servico = servico))
        }
        val linhas = (1..8).map { "L$it" }.toSet()
        val r = repo(falso) { instante }

        val primeira = r.buscarSppoDetalhado(linhas)
        assertTrue(primeira.coberturaParcial)
        assertEquals(setOf("L1", "L3", "L4", "L5", "L6"), primeira.linhasAtendidas)

        instante += VeiculosRepository.INTERVALO_ITS_MS
        val segunda = r.buscarSppoDetalhado(linhas)
        assertTrue(segunda.coberturaParcial)
        assertTrue("L7" in segunda.linhasAtendidas && "L8" in segunda.linhasAtendidas)
    }
}
