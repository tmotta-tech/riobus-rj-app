package br.com.riobusrj

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.network.ParseUtils
import br.com.riobusrj.data.source.BrtParser
import br.com.riobusrj.data.source.SppoParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * Testes com os payloads REAIS coletados na documentação (14/07/2026).
 * Rodar: ./gradlew test
 */
class ParsersTest {

    // ---------- SPPO ----------

    private val sppoReal = """
        [{"ordem":"B71054","latitude":"-22,88946","longitude":"-43,29224",
          "datahora":"1783998479000","velocidade":"0","linha":"LECD132",
          "datahoraenvio":"1783998480000","datahoraservidor":"1783998511000"},
         {"ordem":"B71054","latitude":"-22,88900","longitude":"-43,29200",
          "datahora":"1783998539000","velocidade":"12","linha":"LECD132",
          "datahoraenvio":"1783998540000","datahoraservidor":"1783998551000"},
         {"ordem":"C41321","latitude":"-22,90000","longitude":"-43,20000",
          "datahora":"1783998479000","velocidade":"25","linha":"100",
          "datahoraenvio":"1783998480000","datahoraservidor":"1783998511000"}]
    """.trimIndent()

    @Test
    fun `sppo normaliza virgula, epoch ms string e filtra por linha`() {
        val v = SppoParser.parseVeiculos(sppoReal, setOf("LECD132"))
        assertEquals(1, v.size) // 2 pings do mesmo carro → só o mais recente
        assertEquals("B71054", v[0].prefixo)
        assertEquals(-22.889, v[0].latitude, 1e-3)
        assertEquals(1783998539000L, v[0].timestampMs)
        assertEquals(12.0, v[0].velocidadeKmh!!, 1e-6)
    }

    @Test
    fun `sppo filtro case-insensitive e multiplas linhas`() {
        val v = SppoParser.parseVeiculos(sppoReal, setOf("lecd132", "100"))
        assertEquals(2, v.size)
    }

    @Test
    fun `sppo payload invalido devolve vazio`() {
        assertTrue(SppoParser.parseVeiculos("não é json", setOf("100")).isEmpty())
    }

    @Test
    fun `sppo schema atual da linha 415 aceita numeros aliases e mantem ping mais recente`() {
        val raw = """
            [
              {"id_veiculo":41501,"latitude":-22.88946,"longitude":-43.29224,
               "datetime":"2026-08-16T12:00:00Z","velocidade":0,"servico":415,
               "sentido":"IDA","direcao":90},
              {"id_veiculo":41501,"latitude":-22.88900,"longitude":-43.29200,
               "datetime":"2026-08-16T12:02:00Z","velocidade":12,"servico":415,
               "sentido":"volta","direcao":180},
              {"id_veiculo":41502,"latitude":-22.90000,"longitude":-43.20000,
               "datetime":"2026-08-16T12:01:00Z","velocidade":25,"servico":100,
               "sentido":"ida","direcao":270}
            ]
        """.trimIndent()

        val v = SppoParser.parseVeiculos(raw, setOf(" 415 "))

        assertEquals(1, v.size)
        assertEquals("41501", v[0].prefixo)
        assertEquals("415", v[0].linhaCodigo)
        assertEquals(-22.889, v[0].latitude, 1e-6)
        assertEquals(-43.292, v[0].longitude, 1e-6)
        assertEquals(12.0, v[0].velocidadeKmh!!, 1e-6)
        assertEquals("volta", v[0].sentido)
        assertEquals(180f, v[0].direcaoGraus)
        // "Z" é UTC de verdade desde setembro de 2026.
        assertEquals(OffsetDateTime.parse("2026-08-16T12:02:00Z").toInstant().toEpochMilli(), v[0].timestampMs)
    }

    @Test
    fun `sppo schema atual aceita aliases de envio servidor e offset explicito`() {
        val raw = """
            [
              {"id_veiculo":"A","latitude":"-22,90","longitude":"-43,20",
               "datetime":null,"datetime_envio":"2026-08-16T12:00:00-03:00",
               "servico":" 415 ","sentido":"I","direcaoGraus":45},
              {"id_veiculo":"B","latitude":-22.91,"longitude":-43.21,
               "datetime":null,"datetime_envio":null,
               "datetime_servidor":"2026-08-16T15:00:00+00:00",
               "servico":415,"sentido":"2","direcao":270}
            ]
        """.trimIndent()

        val v = SppoParser.parseVeiculos(raw, setOf("415"))

        assertEquals(2, v.size)
        val a = v.first { it.prefixo == "A" }
        val b = v.first { it.prefixo == "B" }
        assertEquals("ida", a.sentido)
        assertEquals(45f, a.direcaoGraus)
        assertEquals(OffsetDateTime.parse("2026-08-16T12:00:00-03:00").toInstant().toEpochMilli(), a.timestampMs)
        assertEquals("volta", b.sentido)
        assertEquals(270f, b.direcaoGraus)
        assertEquals(OffsetDateTime.parse("2026-08-16T15:00:00+00:00").toInstant().toEpochMilli(), b.timestampMs)
    }

    @Test
    fun `sppo troca de servico deduplica antes de aplicar filtro`() {
        val raw = """
            [
              {"id_veiculo":"97901","latitude":-22.90,"longitude":-43.20,
               "datetime":"2026-08-18T12:00:00Z","servico":"979"},
              {"id_veiculo":"97901","latitude":-22.91,"longitude":-43.21,
               "datetime":"2026-08-18T12:01:00Z","servico":"779"}
            ]
        """.trimIndent()

        assertTrue(SppoParser.parseVeiculos(raw, setOf("979")).isEmpty())
        val atual = SppoParser.parseVeiculos(raw, setOf("779"))
        assertEquals(1, atual.size)
        assertEquals("779", atual.single().linhaCodigo)
        assertEquals(-22.91, atual.single().latitude, 1e-6)
    }

    @Test
    fun `sppo ping mais novo invalido ainda remove ping antigo de outra linha`() {
        val raw = """
            [
              {"id_veiculo":"97901","latitude":-22.90,"longitude":-43.20,
               "datetime":"2026-08-18T12:00:00Z","servico":"979"},
              {"id_veiculo":"97901","latitude":null,"longitude":null,
               "datetime":"2026-08-18T12:01:00Z","servico":"779"}
            ]
        """.trimIndent()

        assertTrue(SppoParser.parseVeiculos(raw, setOf("979")).isEmpty())
        assertTrue(SppoParser.parseVeiculos(raw, setOf("779")).isEmpty())
    }

    @Test
    fun `sppo empate no gps usa envio mais novo e desempata pelo registro posterior`() {
        val raw = """
            [
              {"id_veiculo":"97901","latitude":-22.90,"longitude":-43.20,
               "datetime":"2026-08-18T12:00:00Z","datetime_envio":"2026-08-18T12:01:00Z",
               "servico":"979"},
              {"id_veiculo":"97901","latitude":-22.91,"longitude":-43.21,
               "datetime":"2026-08-18T12:00:00Z","datetime_envio":"2026-08-18T12:02:00Z",
               "servico":"779"},
              {"id_veiculo":"97901","latitude":-22.92,"longitude":-43.22,
               "datetime":"2026-08-18T12:00:00Z","datetime_envio":"2026-08-18T12:02:00Z",
               "servico":"779"}
            ]
        """.trimIndent()

        val atual = SppoParser.parseVeiculos(raw, setOf("779"))
        assertEquals(1, atual.size)
        assertEquals(-22.92, atual.single().latitude, 1e-6)
    }

    @Test
    fun `sppo registro sem timestamp nao substitui ping com timestamp valido`() {
        val raw = """
            [
              {"id_veiculo":"97901","latitude":-22.90,"longitude":-43.20,
               "datetime":"2026-08-18T12:00:00Z","servico":"979"},
              {"id_veiculo":"97901","latitude":-22.91,"longitude":-43.21,
               "servico":"779"}
            ]
        """.trimIndent()

        val antigo = SppoParser.parseVeiculos(raw, setOf("979"), agoraMs = AGORA_SPPO_AGOSTO)
        assertEquals(1, antigo.size)
        assertEquals("979", antigo.single().linhaCodigo)
        assertTrue(SppoParser.parseVeiculos(raw, setOf("779"), agoraMs = AGORA_SPPO_AGOSTO).isEmpty())
    }

    @Test
    fun `sppo sem qualquer timestamp preserva zero`() {
        val raw = """[{"id_veiculo":"S1","latitude":-22.9,"longitude":-43.2,"servico":"100"}]"""

        val veiculo = SppoParser.parseVeiculos(raw, setOf("100"), agoraMs = AGORA_SPPO_AGOSTO).single()

        assertEquals(0L, veiculo.timestampMs)
    }

    private val AGORA_SPPO_AGOSTO = OffsetDateTime.parse("2026-08-18T12:02:00Z").toInstant().toEpochMilli()

    // ---------- Regressão de 24/09/2026: SPPO em UTC e ônibus fantasmas ----------

    private val agoraSetembro = OffsetDateTime.parse("2026-09-25T02:24:10Z").toInstant().toEpochMilli()

    private fun pingSppo(prefixo: String, servico: String = "SN355", sentido: String = "I", datetime: String = "2026-09-25T02:24:02Z") =
        """{"id_veiculo":"$prefixo","servico":"$servico","sentido":"$sentido","latitude":-22.90673,
           "longitude":-43.18204,"velocidade":21.0,"direcao":165.1,"datetime":"$datetime"}"""

    @Test
    fun `sppo recusa payload inteiro de 3h antes em vez de mostra-lo como atual`() {
        val raw = "[${pingSppo("B44571", datetime = "2026-09-24T23:24:02Z")}]"
        assertTrue(SppoParser.parseVeiculos(raw, setOf("SN355"), agoraMs = agoraSetembro).isEmpty())
    }

    @Test
    fun `sppo descarta ping atrasado quando o resto do payload e atual`() {
        val raw = "[${pingSppo("B44571")},${pingSppo("B1", datetime = "2026-09-25T01:30:00Z")}]"
        val v = SppoParser.parseVeiculos(raw, setOf("SN355"), agoraMs = agoraSetembro)
        assertEquals(listOf("B44571"), v.map { it.prefixo })
    }

    @Test
    fun `sppo marca sinal atrasado o gps com mais de 2 min que a origem ainda publica`() {
        val raw = "[${pingSppo("B44571")},${pingSppo("D13151", datetime = "2026-09-25T02:20:10Z")}]"
        val v = SppoParser.parseVeiculos(raw, setOf("SN355"), agoraMs = agoraSetembro)
        assertEquals(mapOf("B44571" to false, "D13151" to true), v.associate { it.prefixo to it.sinalAtrasado })
    }

    @Test
    fun `sppo oculta onibus sem sentido so na linha que informa sentido`() {
        val raw = "[${pingSppo("B44571")},${pingSppo("GARAGEM", sentido = "")},${pingSppo("CIRC", sentido = "C")}," +
            "${pingSppo("A", servico = "603", sentido = "")}]"
        val v = SppoParser.parseVeiculos(raw, setOf("SN355", "603"), agoraMs = agoraSetembro)
        assertEquals(setOf("B44571", "CIRC", "A"), v.map { it.prefixo }.toSet())
    }

    @Test
    fun `sppo usa envio quando o registro novo nao tem horario do gps`() {
        val raw = """
            [
              {"id_veiculo":"97901","latitude":-22.90,"longitude":-43.20,
               "datetime":"2026-08-18T10:00:00Z","servico":"979"},
              {"id_veiculo":"97901","latitude":-22.91,"longitude":-43.21,
               "datetime":null,"datetime_envio":"2026-08-18T10:01:00Z","servico":"779"}
            ]
        """.trimIndent()

        val atual = SppoParser.parseVeiculos(raw, setOf("779"))
        assertEquals(1, atual.size)
        assertEquals("779", atual.single().linhaCodigo)
        assertEquals(-22.91, atual.single().latitude, 1e-6)
        assertTrue(SppoParser.parseVeiculos(raw, setOf("979")).isEmpty())
    }

    // ---------- BRT ----------

    private val brtReal = """
        {"veiculos":[
          {"codigo":"901011","placa":"RIV8A74","linha":"22",
           "latitude":-23.000103,"longitude":-43.365673,"dataHora":1782953672000,
           "velocidade":45.1,"id_migracao_trajeto":"8971","sentido":"volta",
           "trajeto":"22 - JARDIM OCEANICO X ALVORADA (PARADOR) [VOLTA]",
           "hodometro":282330.7,"direcao":267,"ignicao":1,
           "capacidadePeVeiculo":0,"capacidadeSentadoVeiculo":0},
          {"codigo":"902000","placa":"XXX0000","linha":"0",
           "latitude":-22.95,"longitude":-43.36,"dataHora":1782953672000,
           "velocidade":0,"id_migracao_trajeto":"","sentido":"",
           "trajeto":"","hodometro":1.0,"direcao":0,"ignicao":0,
           "capacidadePeVeiculo":0,"capacidadeSentadoVeiculo":0}]}
    """.trimIndent()

    // "agora" coerente com o dataHora do payload (o parser descarta pings
    // com mais de 1 h — frota estacionada que o feed BRT continua listando)
    private val brtAgora = 1782953672000L + 60_000

    @Test
    fun `brt payload real com envelope objeto e numeros nativos`() {
        val v = BrtParser.parseVeiculos(brtReal, agoraMs = brtAgora)
        assertEquals(1, v.size) // linha "0" (sem serviço) descartada
        assertEquals("901011", v[0].prefixo)
        assertEquals("22", v[0].linhaCodigo)
        assertEquals(267f, v[0].direcaoGraus)
        assertEquals("volta", v[0].sentido)
        assertEquals(1782953672000L, v[0].timestampMs)
    }

    @Test
    fun `brt filtro por linha`() {
        assertEquals(1, BrtParser.parseVeiculos(brtReal, "22", brtAgora).size)
        assertEquals(0, BrtParser.parseVeiculos(brtReal, "50", brtAgora).size)
    }

    @Test
    fun `brt ping com mais de 1h (garagem) e descartado`() {
        val umDiaDepois = 1782953672000L + 24 * 60 * 60_000
        assertEquals(0, BrtParser.parseVeiculos(brtReal, null, umDiaDepois).size)
    }

    @Test
    fun `brt descarta sinal com mais de 10 min`() {
        assertEquals(1, BrtParser.parseVeiculos(brtReal, null, 1782953672000L + 9 * 60_000).size)
        assertEquals(0, BrtParser.parseVeiculos(brtReal, null, 1782953672000L + 11 * 60_000).size)
    }

    @Test
    fun `brt descarta ignicao desligada e parado mas nao quem anda ou nao informa`() {
        fun brt(codigo: String, extra: String) =
            """{"codigo":"$codigo","linha":"50","latitude":-22.96,"longitude":-43.39,"dataHora":1782953672000,$extra}"""
        val raw = """{"veiculos":[${brt("DESLIGADO", "\"ignicao\":0,\"velocidade\":1.8")},""" +
            """${brt("LIGADO", "\"ignicao\":1,\"velocidade\":0")},${brt("SEM", "\"velocidade\":0")}]}"""
        val v = BrtParser.parseVeiculos(raw, agoraMs = brtAgora)
        assertEquals(setOf("LIGADO", "SEM"), v.map { it.prefixo }.toSet())
    }

    @Test
    fun `brt sem timestamp nao finge ping atual`() {
        val raw = """{"veiculos":[{"codigo":"B1","linha":"22","latitude":-23.0,"longitude":-43.3}]}"""

        assertTrue(BrtParser.parseVeiculos(raw, agoraMs = brtAgora).isEmpty())
    }

    // ---------- ParseUtils ----------

    @Test
    fun `epoch em segundos ou lixo e rejeitado`() {
        assertNull(ParseUtils.toEpochMsFlex("1783998479")) // segundos, não ms
        assertNull(ParseUtils.toEpochMsFlex("abc"))
        assertEquals(1783998479000L, ParseUtils.toEpochMsFlex("1783998479000"))
    }

    @Test
    fun `sanitize devolve lista vazia quando nao ha json`() {
        assertEquals("[]", ParseUtils.sanitizeJson("<html>erro 500</html>"))
    }

    @Test
    fun `sanitize ignora colchete de warning antes do json real`() {
        val raw = "Warning: tipo [System.Int32] invalido<br>" +
            "[{\"Id\":1,\"Descricao\":\"415T ROTA\"}]"

        assertEquals("[{\"Id\":1,\"Descricao\":\"415T ROTA\"}]", ParseUtils.sanitizeJson(raw))
    }

    @Test
    fun `sanitize preserva escapes e delimitadores na string`() {
        val raw = """Warning: {"Descricao":"rota \" [ida] {teste}"} fim"""

        assertEquals(
            """{"Descricao":"rota \" [ida] {teste}"}""",
            ParseUtils.sanitizeJson(raw)
        )
    }
}
