package br.com.riobusrj

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.source.WorkerParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkerParserTest {

    // Trecho de resposta REAL do worker em produção (14/07/2026)
    private val respostaReal = """
        {"veiculos":[
          {"prefixo":"A71600","latitude":-22.91078,"longitude":-43.17154,
           "velocidadeKmh":21,"timestampMs":1784068181000,"linhaCodigo":"100",
           "direcaoGraus":92.5,"fonte":"SPPO"},
          {"prefixo":"901008","latitude":-23.003937,"longitude":-43.322601,
           "velocidadeKmh":0.8,"timestampMs":1784068194000,"linhaCodigo":"22",
           "linhaNome":"22 - ALVORADA X JARDIM OCEANICO (PARADOR) [IDA]",
           "sentido":"ida","direcaoGraus":116,"fonte":"BRT"},
          {"prefixo":"RJ185124","latitude":-22.86776,"longitude":-43.19778,
           "velocidadeKmh":17,"timestampMs":1784068217348,"linhaCodigo":"100D",
           "sentido":"volta","fonte":"DETRO"},
          {"prefixo":"903027","latitude":-22.87654,"longitude":-43.329517,
           "velocidadeKmh":0,"timestampMs":1784067376000,"linhaCodigo":"42",
           "linhaNome":"42 - GALEAO X MANACEIA (PARADOR) [IDA]",
           "sentido":"ida","direcaoGraus":null,"fonte":"BRT"}
        ],"falhas":[],"geradoEm":1784068219343}
    """.trimIndent()

    @Test
    fun `resposta real do worker vira modelo comum com as tres fontes`() {
        val (veiculos, falhas) = WorkerParser.parse(respostaReal)
        assertEquals(4, veiculos.size)
        assertTrue(falhas.isEmpty())
        assertEquals(Fonte.SPPO, veiculos[0].fonte)
        assertEquals(92.5f, veiculos[0].direcaoGraus)
        assertEquals(Fonte.BRT, veiculos[1].fonte)
        assertEquals(116f, veiculos[1].direcaoGraus)
        assertEquals(Fonte.DETRO, veiculos[2].fonte)
        assertEquals("volta", veiculos[2].sentido)
        // direcaoGraus null no JSON não pode quebrar nem virar 0
        assertEquals(null, veiculos[3].direcaoGraus)
    }

    @Test
    fun `onibus publicado com atraso pela origem chega marcado`() {
        val resposta = """
            {"veiculos":[
              {"prefixo":"C47467","latitude":-22.9482,"longitude":-43.36,"velocidadeKmh":5,
               "timestampMs":1791929096000,"linhaCodigo":"691","sentido":"I","fonte":"SPPO","atrasado":true},
              {"prefixo":"A72010","latitude":-22.9271,"longitude":-43.3605,"velocidadeKmh":20,
               "timestampMs":1791929600000,"linhaCodigo":"691","sentido":"V","fonte":"SPPO"}
            ],"falhas":[]}
        """.trimIndent()
        val (veiculos, _) = WorkerParser.parse(resposta)
        assertEquals(listOf(true, false), veiculos.map { it.sinalAtrasado })
    }

    @Test
    fun `falhas reportadas pelo worker sao repassadas`() {
        val raw = """{"veiculos":[],"falhas":["upstream 502 em dados.mobilidade.rio"]}"""
        val (veiculos, falhas) = WorkerParser.parse(raw)
        assertTrue(veiculos.isEmpty())
        assertEquals(1, falhas.size)
    }

    @Test
    fun `resposta invalida nao lanca`() {
        val (veiculos, falhas) = WorkerParser.parse("<html>erro</html>")
        assertTrue(veiculos.isEmpty())
        assertTrue(falhas.isNotEmpty())
    }

    @Test
    fun `fonte desconhecida e coordenada invalida sao descartadas`() {
        val raw = """{"veiculos":[
            {"prefixo":"X","latitude":-22.9,"longitude":-43.2,"linhaCodigo":"1","fonte":"METRO"},
            {"prefixo":"Y","latitude":0.0,"longitude":0.0,"linhaCodigo":"1","fonte":"SPPO"}
        ],"falhas":[]}"""
        assertTrue(WorkerParser.parse(raw).veiculos.isEmpty())
    }

    @Test
    fun `snapshot stale preserva horario observado e estado da fonte`() {
        val observadoEm = 1_786_900_000_000L
        val raw = """{"veiculos":[
            {"prefixo":"C47527","latitude":-22.9,"longitude":-43.2,
             "timestampMs":1786899900000,"linhaCodigo":"380","fonte":"SPPO"}
        ],"falhas":[],"statusFontes":{"SPPO":{"ok":true,"estado":"stale",
        "veiculos":1,"falhas":0,"observadoEm":$observadoEm}}}"""

        val resultado = WorkerParser.parse(raw, agoraMs = observadoEm + 60_000)

        assertEquals(EstadoFonte.STALE, resultado.statusFontes.getValue(Fonte.SPPO).estado)
        assertEquals(observadoEm, resultado.veiculos.single().recebidoEmMs)
    }

    @Test
    fun `worker preserva timestamp ausente como zero e rota interna`() {
        val raw = """{"veiculos":[
            {"prefixo":"D1","latitude":-22.9,"longitude":-43.2,
             "timestampMs":0,"linhaCodigo":"100D","rotaId":321,
             "fonte":"DETRO"}],"statusFontes":{"DETRO":{
             "ok":true,"estado":"fresh","veiculos":1,"dadosEm":null}}}"""

        val veiculo = WorkerParser.parse(raw, agoraMs = 1_800_000_000_000L).veiculos.single()

        assertEquals(0L, veiculo.timestampMs)
        assertEquals(321L, veiculo.rotaId)
    }

    @Test
    fun `falta de horario do GPS no DETRO nao vira sinal atrasado, nas outras fontes vira`() {
        fun status(fonte: Fonte, estado: String) = WorkerParser.parse(
            """{"veiculos":[{"prefixo":"D1","latitude":-22.9,"longitude":-43.2,"timestampMs":0,
                "linhaCodigo":"100","fonte":"$fonte"}],"statusFontes":{"$fonte":{
                "ok":true,"estado":"$estado","veiculos":1,"dadosEm":null}}}""",
            agoraMs = 1_800_000_000_000L
        ).statusFontes.getValue(fonte)

        assertEquals(EstadoFonte.FRESH, status(Fonte.DETRO, "fresh").estado)
        assertEquals(true, status(Fonte.DETRO, "fresh").semHorarioGps)
        assertEquals(EstadoFonte.STALE, status(Fonte.DETRO, "stale").estado)
        assertEquals(EstadoFonte.STALE, status(Fonte.SPPO, "fresh").estado)
    }
}
