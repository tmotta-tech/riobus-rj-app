package br.com.riobusrj.data.repository

import br.com.riobusrj.data.model.LinhaDetro
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class DetroTracadoRepositoryTest {
    @Test
    fun `falha de um id interno preserva geometria dos demais`() = runTest {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val linha = chain.request().url.queryParameter("linha")
            if (linha == "10") throw IOException("origem indisponivel")
            val corpo = """
                {"schemaVersion":1,"fonte":"DETRO","empresa":1536,"linha":11,
                 "segmentos":[{"sentido":"ida","estado":"fresh","observadoEm":1700000000000,
                 "pontos":[{"latitude":-22.9,"longitude":-43.2},{"latitude":-22.8,"longitude":-43.1}]}]}
            """.trimIndent()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(corpo.toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val linhas = listOf(
            LinhaDetro(10, 1319, "415T", "415T CAXIAS - BARRA", ""),
            LinhaDetro(11, 1536, "415T", "415T CAXIAS - BARRA", "")
        )

        val resultado = DetroTracadoRepository(client, "https://riobus.example").tracados(linhas)

        assertEquals(listOf(11L), resultado.map { it.idInterno })
        assertEquals(1536, resultado.single().segmentos.single().origem.idEmpresa)
    }

    @Test
    fun `ids internos repetidos fazem uma unica requisicao`() = runTest {
        var chamadas = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            chamadas++
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(502)
                .message("Bad Gateway")
                .body("{}".toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val repetida = LinhaDetro(10, 1319, "415T", "415T CAXIAS - BARRA", "")

        DetroTracadoRepository(client, "https://riobus.example").tracados(listOf(repetida, repetida))

        assertEquals(1, chamadas)
    }
}
