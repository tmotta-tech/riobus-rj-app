package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.PontoGeografico
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.util.GeoUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjecaoTracadoTest {

    private val agora = 1_000_000_000L
    private val latBase = -22.9
    private val lonBase = -43.2

    /** ~1 m em graus de latitude. */
    private val metroLat = 1.0 / 111_320.0

    private fun aoNorte(metros: Double, leste: Double = 0.0) = PontoGeografico(
        latBase + metros * metroLat,
        lonBase + leste * metroLat / kotlin.math.cos(latBase * Math.PI / 180.0)
    )

    /** Rua reta de 2 km para o norte. */
    private val reta = Trilho(listOf(aoNorte(0.0), aoNorte(2_000.0)), afastamentoMaximoM = 50.0)

    /** 500 m para o norte, depois 500 m para o leste. */
    private val esquina = Trilho(listOf(aoNorte(0.0), aoNorte(500.0), aoNorte(500.0, leste = 500.0)), 50.0)

    private fun veiculo(
        metrosAoNorte: Double,
        leste: Double = 0.0,
        sinalAtrasado: Boolean = false,
        recebidoEmMs: Long = agora,
        gpsMs: Long = recebidoEmMs,
        sentido: String? = null
    ): Veiculo {
        val p = aoNorte(metrosAoNorte, leste)
        return Veiculo(
            prefixo = "A1", latitude = p.latitude, longitude = p.longitude, velocidadeKmh = null,
            timestampMs = gpsMs, linhaCodigo = "100", fonte = Fonte.SPPO,
            recebidoEmMs = recebidoEmMs, sinalAtrasado = sinalAtrasado, sentido = sentido
        )
    }

    private fun metrosAoNorteDe(p: PontoGeografico) = (p.latitude - latBase) / metroLat

    @Test
    fun `anda pelo tracado na velocidade media`() {
        // 36 km/h = 10 m/s: em 20 s, 200 m adiante.
        val ancora = ancorar(veiculo(500.0), listOf(reta), 36.0, rumoGraus = 0f, agoraMs = agora)!!
        assertEquals(1, ancora.sentido)
        assertEquals(700.0, metrosAoNorteDe(ancora.posicaoEm(agora + 20_000)), 1.0)
    }

    @Test
    fun `na volta anda contra o sentido do tracado`() {
        val ancora = ancorar(veiculo(500.0), listOf(reta), 36.0, rumoGraus = 180f, agoraMs = agora)!!
        assertEquals(-1, ancora.sentido)
        assertEquals(300.0, metrosAoNorteDe(ancora.posicaoEm(agora + 20_000)), 1.0)
    }

    @Test
    fun `dobra a esquina em vez de cortar caminho`() {
        val ancora = ancorar(veiculo(400.0), listOf(esquina), 36.0, rumoGraus = 0f, agoraMs = agora)!!
        // 20 s a 10 m/s: 100 m até a esquina e 100 m para o leste.
        val p = ancora.posicaoEm(agora + 20_000)
        assertEquals(500.0, metrosAoNorteDe(p), 1.0)
        val leste = GeoUtils.distanciaMetros(p.latitude, p.longitude, p.latitude, aoNorte(500.0).longitude)
        assertEquals(100.0, leste, 2.0)
    }

    @Test
    fun `seta acompanha o trecho do tracado na curva`() {
        val ancora = ancorar(veiculo(400.0), listOf(esquina), 36.0, rumoGraus = 0f, agoraMs = agora)!!
        assertEquals(0f, ancora.rumoEm(agora + 5_000), 1f) // ainda subindo para o norte
        assertEquals(90f, ancora.rumoEm(agora + 20_000), 1f) // já dobrou para o leste
    }

    @Test
    fun `na volta a seta aponta contra o tracado`() {
        val ancora = ancorar(veiculo(500.0), listOf(reta), 36.0, rumoGraus = 180f, agoraMs = agora)!!
        assertEquals(180f, ancora.rumoEm(agora + 5_000), 1f)
    }

    @Test
    fun `rumo gira pelo lado curto`() {
        assertEquals(370f, rumoMaisPerto(350f, 10f), 0.01f)
        assertEquals(-10f, rumoMaisPerto(10f, 350f), 0.01f)
        assertEquals(90f, rumoMaisPerto(90f, 90f), 0.01f)
        // Depois de muitas voltas o valor desenhado cresce, e o alvo continua de 0 a 360.
        assertEquals(1_080f, rumoMaisPerto(1_000f, 0f), 0.01f)
    }

    @Test
    fun `para no fim da janela e no teto de avanco`() {
        val ancora = ancorar(veiculo(0.0), listOf(reta), 36.0, rumoGraus = 0f, agoraMs = agora)!!
        // 10 m/s × 75 s = 750 m, mas o teto é 300 m.
        assertEquals(PROJECAO_AVANCO_MAXIMO_M, ancora.distanciaEm(agora + 200_000), 1.0)
        assertTrue(ancora.parado(agora + PROJECAO_JANELA_MS))
    }

    @Test
    fun `nao passa da ponta do tracado`() {
        val ancora = ancorar(veiculo(1_950.0), listOf(reta), 36.0, rumoGraus = 0f, agoraMs = agora)!!
        assertEquals(reta.comprimentoM, ancora.distanciaEm(agora + 60_000), 0.01)
    }

    @Test
    fun `fica no gps quando nao da para confiar`() {
        val v = veiculo(500.0)
        assertNull("sem rumo", ancorar(v, listOf(reta), 36.0, null, agora))
        assertNull("parado", ancorar(v, listOf(reta), 2.0, 0f, agora))
        assertNull("sem media", ancorar(v, listOf(reta), null, 0f, agora))
        assertNull("sem tracado", ancorar(v, emptyList(), 36.0, 0f, agora))
        assertNull("rumo atravessado", ancorar(v, listOf(reta), 36.0, 90f, agora))
        assertNull("longe do tracado", ancorar(veiculo(500.0, leste = 120.0), listOf(reta), 36.0, 0f, agora))
        assertNull("sinal atrasado", ancorar(veiculo(500.0, sinalAtrasado = true), listOf(reta), 36.0, 0f, agora))
        assertNull(
            "posição velha",
            ancorar(veiculo(500.0, recebidoEmMs = agora - 5 * 60_000), listOf(reta), 36.0, 0f, agora)
        )
    }

    @Test
    fun `escolhe o tracado mais perto do onibus`() {
        val longe = Trilho(listOf(aoNorte(0.0, leste = 40.0), aoNorte(2_000.0, leste = 40.0)), 50.0)
        val ancora = ancorar(veiculo(500.0, leste = 5.0), listOf(longe, reta), 36.0, 0f, agora)!!
        assertSame(reta, ancora.trilho)
    }

    @Test
    fun `parte adiantado por tres quartos da idade do gps`() {
        // GPS de 40 s atrás a 10 m/s: desconta 30 s, 300 m adiante quando o dado chega.
        val ancora = ancorar(veiculo(500.0, gpsMs = agora - 40_000), listOf(reta), 36.0, 0f, agora)!!
        assertEquals(800.0, metrosAoNorteDe(ancora.posicaoEm(agora)), 1.0)
        assertEquals(900.0, metrosAoNorteDe(ancora.posicaoEm(agora + 10_000)), 1.0)
    }

    @Test
    fun `desconto da idade tem teto`() {
        // 2,5 min de idade a 5 m/s: conta só o teto de 60 s, e dele 3/4 (45 s = 225 m).
        val ancora = ancorar(veiculo(500.0, gpsMs = agora - 150_000), listOf(reta), 18.0, 0f, agora)!!
        assertEquals(45_000L, ancora.idadeCompensadaMs)
        assertEquals(725.0, metrosAoNorteDe(ancora.posicaoEm(agora)), 1.0)
    }

    @Test
    fun `ping novo adiantado um pouco atras segura o onibus`() {
        val anterior = ancorar(veiculo(500.0, gpsMs = agora - 20_000), listOf(reta), 18.0, 0f, agora)!!
        // 30 s depois o desenhado está em 500 + (30 + 15) s × 5 m/s = 725 m.
        val depois = agora + 30_000
        // O ping novo diz 600 m com 20 s de idade: adiantado, 675 m — 50 m atrás do desenhado.
        val nova = ancorar(veiculo(600.0, recebidoEmMs = depois, gpsMs = depois - 20_000), listOf(reta), 18.0, 0f, depois)!!
        val ajustada = semRecuo(anterior, nova, depois)
        assertEquals(725.0, metrosAoNorteDe(ajustada.posicaoEm(depois)), 1.0)
        assertEquals(725.0, metrosAoNorteDe(ajustada.posicaoEm(depois + 4_000)), 1.0)
        assertEquals(775.0, metrosAoNorteDe(ajustada.posicaoEm(depois + 20_000)), 1.0)
    }

    @Test
    fun `ping um pouco atras segura o onibus onde estava`() {
        val anterior = ancorar(veiculo(500.0), listOf(reta), 36.0, 0f, agora)!!
        // Desenhado em 700 m; o ping novo diz 650 m.
        val depois = agora + 20_000
        val nova = ancorar(veiculo(650.0, recebidoEmMs = depois), listOf(reta), 36.0, 0f, depois)!!
        val ajustada = semRecuo(anterior, nova, depois)
        assertEquals(700.0, metrosAoNorteDe(ajustada.posicaoEm(depois)), 1.0)
        // Segura até a conta passar dos 700 m (5 s a 10 m/s), e depois anda.
        assertEquals(700.0, metrosAoNorteDe(ajustada.posicaoEm(depois + 4_000)), 1.0)
        assertEquals(750.0, metrosAoNorteDe(ajustada.posicaoEm(depois + 10_000)), 1.0)
    }

    @Test
    fun `ping muito atras ou em outro sentido vale o ping`() {
        val anterior = ancorar(veiculo(500.0), listOf(reta), 36.0, 0f, agora)!!
        val depois = agora + 30_000 // desenhado em 800 m
        val muitoAtras = ancorar(veiculo(500.0, recebidoEmMs = depois), listOf(reta), 36.0, 0f, depois)!!
        assertEquals(0.0, semRecuo(anterior, muitoAtras, depois).avancoMinimoM, 0.0)
        val voltando = ancorar(veiculo(780.0, recebidoEmMs = depois), listOf(reta), 36.0, 180f, depois)!!
        assertEquals(0.0, semRecuo(anterior, voltando, depois).avancoMinimoM, 0.0)
    }

    @Test
    fun `junta shape do gtfs e sentidos do detro por linha`() {
        val trilhos = trilhosPorLinha(
            tracados = mapOf("sppo:100" to listOf(latBase to lonBase, latBase + 0.01 to lonBase), "sppo:vazio" to emptyList()),
            tracadosDetro = emptyMap()
        )
        assertNotNull(trilhos["sppo:100"])
        assertNull(trilhos["sppo:vazio"])
    }

    /** Ida pela rua da esquerda (para o norte); volta por outra rua, 200 m a leste (para o sul). */
    private val idaGeral = Trilho(listOf(aoNorte(0.0), aoNorte(2_000.0)), 50.0)
    private val ida = Trilho(listOf(aoNorte(0.0), aoNorte(2_000.0)), 50.0, direcao = 0)
    private val volta = Trilho(listOf(aoNorte(2_000.0, leste = 200.0), aoNorte(0.0, leste = 200.0)), 50.0, direcao = 1)

    @Test
    fun `na volta por outra rua anda no shape da volta`() {
        val v = veiculo(1_000.0, leste = 200.0, sentido = "V")
        // Antes só havia o shape geral (a ida), a 200 m: o ônibus ficava parado no GPS.
        assertNull(ancorar(v, listOf(idaGeral), 36.0, rumoGraus = 180f, agoraMs = agora))

        val ancora = ancorar(v, listOf(idaGeral, ida, volta), 36.0, rumoGraus = 180f, agoraMs = agora)!!
        assertSame(volta, ancora.trilho)
        assertEquals(1, ancora.sentido)
        assertEquals(800.0, metrosAoNorteDe(ancora.posicaoEm(agora + 20_000)), 1.0)
    }

    @Test
    fun `ida prefere o shape do sentido ao geral`() {
        val ancora = ancorar(veiculo(500.0, sentido = "I"), listOf(idaGeral, ida, volta), 36.0, 0f, agora)!!
        assertSame(ida, ancora.trilho)
    }

    @Test
    fun `contra o shape do proprio sentido nao anda`() {
        // Sentido "I" mas indo para o sul: dado errado; sem shape geral, fica no GPS.
        assertNull(ancorar(veiculo(500.0, sentido = "I"), listOf(ida, volta), 36.0, rumoGraus = 180f, agoraMs = agora))
    }

    @Test
    fun `fora do shape do sentido volta ao shape geral`() {
        // Sentido "V", mas na rua da ida: o shape da volta está a 200 m; o geral vale, ao contrário.
        val ancora = ancorar(veiculo(500.0, sentido = "V"), listOf(idaGeral, ida, volta), 36.0, 180f, agora)!!
        assertSame(idaGeral, ancora.trilho)
        assertEquals(-1, ancora.sentido)
    }

    @Test
    fun `sem sentido ignora os shapes por sentido`() {
        assertNull(ancorar(veiculo(1_000.0, leste = 200.0), listOf(idaGeral, ida, volta), 36.0, 180f, agora))
    }

    @Test
    fun `sentido da fonte vira direction_id`() {
        assertEquals(0, direcaoDoSentido("I"))
        assertEquals(0, direcaoDoSentido("ida"))
        assertEquals(0, direcaoDoSentido("C"))
        assertEquals(1, direcaoDoSentido("V"))
        assertEquals(1, direcaoDoSentido(" volta "))
        assertNull(direcaoDoSentido("1"))
        assertNull(direcaoDoSentido(null))
    }

    @Test
    fun `junta os shapes por sentido ao shape geral da linha`() {
        val trilhos = trilhosPorLinha(
            tracados = mapOf("sppo:100" to listOf(latBase to lonBase, latBase + 0.01 to lonBase)),
            tracadosDetro = emptyMap(),
            tracadosSentido = mapOf(
                "sppo:100" to mapOf(0 to listOf(latBase to lonBase, latBase + 0.01 to lonBase), 1 to listOf(latBase to lonBase)),
                "sppo:200" to mapOf(1 to listOf(latBase to lonBase, latBase - 0.01 to lonBase))
            )
        )
        assertEquals(listOf(null, 0), trilhos.getValue("sppo:100").map { it.direcao })
        assertEquals(listOf(1), trilhos.getValue("sppo:200").map { it.direcao })
    }

    @Test
    fun `nos primeiros 90 s sem media usa velocidade instantanea conservadora do gps`() {
        // Sem media ainda, GPS diz 40 km/h -> 75% = 30 km/h (8,333 m/s); em 12 s anda 100 m.
        val v = veiculo(500.0).copy(velocidadeKmh = 40.0)
        val ancora = ancorar(v, listOf(reta), velocidadeMediaKmh = null, rumoGraus = 0f, agoraMs = agora)!!
        assertEquals(600.0, metrosAoNorteDe(ancora.posicaoEm(agora + 12_000)), 1.5)

        // Velocidade instantanea muito alta respeita o teto conservador de 35 km/h.
        val rapido = veiculo(500.0).copy(velocidadeKmh = 80.0)
        val ancoraTeto = ancorar(rapido, listOf(reta), velocidadeMediaKmh = null, rumoGraus = 0f, agoraMs = agora)!!
        assertEquals(35.0 / 3.6, ancoraTeto.metrosPorSegundo, 0.01)
    }

    @Test
    fun `freia projecao imediatamente quando ping atual SPPO reporta carro parado`() {
        val parado = veiculo(500.0).copy(velocidadeKmh = 0.0)
        assertNull(ancorar(parado, listOf(reta), velocidadeMediaKmh = 25.0, rumoGraus = 0f, agoraMs = agora))

        // No DETRO a velocidade instantanea pode vir 0 mesmo andando: continua usando a media.
        val detro = veiculo(500.0).copy(fonte = Fonte.DETRO, velocidadeKmh = 0.0)
        assertNotNull(ancorar(detro, listOf(reta), velocidadeMediaKmh = 25.0, rumoGraus = 0f, agoraMs = agora))
    }
}
