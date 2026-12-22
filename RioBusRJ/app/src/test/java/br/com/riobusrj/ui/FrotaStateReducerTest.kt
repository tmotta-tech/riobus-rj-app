package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class FrotaStateReducerTest {

    @Test
    fun `DETRO continua derivando rumo apenas depois da segunda posicao`() {
        val reducer = FrotaStateReducer { 2_000L }
        val selecao = LinhaSelecionada.Detro("100D", "Niteroi - Candelaria")
        val primeira = veiculo("RJ1", -22.9000, -43.2000, Fonte.DETRO, "100D")
        val segunda = veiculo("RJ1", -22.9010, -43.2000, Fonte.DETRO, "100D")

        val estadoInicial = UiState(selecionadas = listOf(selecao))
        val aposPrimeira = reducer.aplicar(
            estadoInicial,
            listOf(Colheita(listOf(primeira), falhou = false, sucessos = listOf(selecao))),
            selecaoDaRodadaAindaAtual = true,
            agora = 1_000L
        ).state
        assertEquals(null, aposPrimeira.veiculos.getValue("DETRO:RJ1").direcaoGraus)

        val aposSegunda = reducer.aplicar(
            aposPrimeira,
            listOf(Colheita(listOf(segunda), falhou = false, sucessos = listOf(selecao))),
            selecaoDaRodadaAindaAtual = true,
            agora = 2_000L
        ).state

        assertNotNull(aposSegunda.veiculos.getValue("DETRO:RJ1").direcaoGraus)
    }

    @Test
    fun `BRT sem rumo nativo nao usa deslocamento para fabricar direcao`() {
        val reducer = FrotaStateReducer { 2_000L }
        val selecao = LinhaSelecionada.Brt("22")
        val primeira = veiculo("901001", -22.9000, -43.2000, Fonte.BRT, "22")
        val segunda = veiculo("901001", -22.9010, -43.2000, Fonte.BRT, "22")
        val estadoInicial = UiState(selecionadas = listOf(selecao))
        val aposPrimeira = reducer.aplicar(
            estadoInicial,
            listOf(Colheita(listOf(primeira), falhou = false, sucessos = listOf(selecao))),
            selecaoDaRodadaAindaAtual = true,
            agora = 1_000L
        ).state

        val aposSegunda = reducer.aplicar(
            aposPrimeira,
            listOf(Colheita(listOf(segunda), falhou = false, sucessos = listOf(selecao))),
            selecaoDaRodadaAindaAtual = true,
            agora = 2_000L
        ).state

        assertEquals(null, aposSegunda.veiculos.getValue("BRT:901001").direcaoGraus)
    }

    // --- regressão do "teletransporte" relatado em 28/08 ---

    @Test
    fun `snapshot antigo do Worker nao joga o onibus para tras`() {
        val reducer = FrotaStateReducer { 300_000L }
        val selecao = LinhaSelecionada.Sppo("371")
        // Posição atual, observada agora.
        val atual = veiculo(
            "A1", -22.9000, -43.2000, Fonte.SPPO, "371",
            timestampMs = 300_000L, recebidoEmMs = 300_000L
        )
        // O mesmo veículo no último snapshot bom do Worker: 4 min mais velho e
        // a quilômetros dali. É isso que chega quando a origem falha.
        val stale = veiculo(
            "A1", -22.8600, -43.2000, Fonte.SPPO, "371",
            timestampMs = 60_000L, recebidoEmMs = 60_000L
        )

        val depoisDaAtual = reducer.aplicar(
            UiState(selecionadas = listOf(selecao)),
            listOf(Colheita(listOf(atual), falhou = false, sucessos = listOf(selecao))),
            selecaoDaRodadaAindaAtual = true,
            agora = 300_000L
        ).state

        val depoisDoStale = reducer.aplicar(
            depoisDaAtual,
            listOf(Colheita(listOf(stale), falhou = false, sucessos = listOf(selecao))),
            selecaoDaRodadaAindaAtual = true,
            agora = 310_000L
        ).state

        val exibido = depoisDoStale.veiculos.getValue("SPPO:A1")
        assertEquals(-22.9000, exibido.latitude, 1e-9)
        // O recebimento também não rejuvenesce: o marcador precisa continuar
        // desbotando enquanto a origem não volta.
        assertEquals(300_000L, exibido.recebidoEmMs)
    }

    @Test
    fun `na mesma rodada a colheita mais nova vence, venha em que ordem vier`() {
        // Quando a SPPO do Worker falha, a rodada traz o snapshot do Worker E a
        // consulta direta. Antes vencia a última da lista.
        val selecao = LinhaSelecionada.Sppo("371")
        val stale = veiculo(
            "A1", -22.8600, -43.2000, Fonte.SPPO, "371",
            timestampMs = 60_000L, recebidoEmMs = 60_000L
        )
        val fresca = veiculo(
            "A1", -22.9000, -43.2000, Fonte.SPPO, "371",
            timestampMs = 300_000L, recebidoEmMs = 300_000L
        )

        for (ordem in listOf(listOf(stale, fresca), listOf(fresca, stale))) {
            val estado = FrotaStateReducer { 300_000L }.aplicar(
                UiState(selecionadas = listOf(selecao)),
                ordem.map { Colheita(listOf(it), falhou = false, sucessos = listOf(selecao)) },
                selecaoDaRodadaAindaAtual = true,
                agora = 300_000L
            ).state
            assertEquals(-22.9000, estado.veiculos.getValue("SPPO:A1").latitude, 1e-9)
        }
    }

    @Test
    fun `posicao volta a andar assim que a origem se recupera`() {
        val reducer = FrotaStateReducer { 0L }
        val selecao = LinhaSelecionada.Sppo("371")
        var estado = UiState(selecionadas = listOf(selecao))

        val sequencia = listOf(
            veiculo("A1", -22.9000, -43.2000, Fonte.SPPO, "371", 300_000L, 300_000L),
            veiculo("A1", -22.8600, -43.2000, Fonte.SPPO, "371", 60_000L, 60_000L),   // stale
            veiculo("A1", -22.9020, -43.2000, Fonte.SPPO, "371", 330_000L, 330_000L)  // recuperou
        )
        for ((i, v) in sequencia.withIndex()) {
            estado = reducer.aplicar(
                estado,
                listOf(Colheita(listOf(v), falhou = false, sucessos = listOf(selecao))),
                selecaoDaRodadaAindaAtual = true,
                agora = 300_000L + i * 10_000L
            ).state
        }

        assertEquals(-22.9020, estado.veiculos.getValue("SPPO:A1").latitude, 1e-9)
    }

    @Test
    fun `ping datado no futuro nao congela o veiculo`() {
        // Achado da auditoria de 29/08: com a guarda de ObservacaoPolicy, um GPS
        // adiantado fixava a posição até o mundo alcançar a hora inventada — que
        // é exatamente o "ônibus travado" que a guarda existe para resolver.
        val reducer = FrotaStateReducer { 0L }
        val selecao = LinhaSelecionada.Sppo("371")
        val agora = 300_000L

        val adiantado = veiculo(
            "A1", -22.9000, -43.2000, Fonte.SPPO, "371",
            timestampMs = agora + 60 * 60_000, recebidoEmMs = agora
        )
        val depois = reducer.aplicar(
            UiState(selecionadas = listOf(selecao)),
            listOf(Colheita(listOf(adiantado), falhou = false, sucessos = listOf(selecao))),
            selecaoDaRodadaAindaAtual = true,
            agora = agora
        ).state
        assertEquals(agora, depois.veiculos.getValue("SPPO:A1").timestampMs)

        // A leitura seguinte, normal, passa — antes ficava barrada por uma hora.
        val normal = veiculo(
            "A1", -22.9100, -43.2000, Fonte.SPPO, "371",
            timestampMs = agora + 15_000, recebidoEmMs = agora + 15_000
        )
        val final = reducer.aplicar(
            depois,
            listOf(Colheita(listOf(normal), falhou = false, sucessos = listOf(selecao))),
            selecaoDaRodadaAindaAtual = true,
            agora = agora + 15_000
        ).state
        assertEquals(-22.9100, final.veiculos.getValue("SPPO:A1").latitude, 1e-9)
    }

    @Test
    fun `snapshot velho com o mesmo GPS nao rejuvenesce o marcador`() {
        // O BRT parado repete `datahora` por horas. `regrediu` deixou de olhar
        // `recebidoEmMs`, então quem protege a expiração é o reducer guardar o
        // recebimento MAIOR dos dois.
        val reducer = FrotaStateReducer { 0L }
        val selecao = LinhaSelecionada.Brt("22")
        val recente = veiculo(
            "901001", -22.9000, -43.2000, Fonte.BRT, "22",
            timestampMs = 100_000L, recebidoEmMs = 300_000L
        )
        val velho = recente.copy(recebidoEmMs = 60_000L)

        var estado = reducer.aplicar(
            UiState(selecionadas = listOf(selecao)),
            listOf(Colheita(listOf(recente), falhou = false, sucessos = listOf(selecao))),
            selecaoDaRodadaAindaAtual = true,
            agora = 300_000L
        ).state
        estado = reducer.aplicar(
            estado,
            listOf(Colheita(listOf(velho), falhou = false, sucessos = listOf(selecao))),
            selecaoDaRodadaAindaAtual = true,
            agora = 310_000L
        ).state

        assertEquals(300_000L, estado.veiculos.getValue("BRT:901001").recebidoEmMs)
    }

    private fun veiculo(
        prefixo: String,
        latitude: Double,
        longitude: Double,
        fonte: Fonte,
        linha: String,
        timestampMs: Long = 1_000L,
        recebidoEmMs: Long = 1_000L
    ) = Veiculo(
        prefixo = prefixo,
        latitude = latitude,
        longitude = longitude,
        velocidadeKmh = 20.0,
        timestampMs = timestampMs,
        linhaCodigo = linha,
        fonte = fonte,
        recebidoEmMs = recebidoEmMs
    )
}
