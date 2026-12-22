package br.com.riobusrj.ui

import br.com.riobusrj.alerta.AlertaSegundoPlanoPolicy
import br.com.riobusrj.data.local.AlertasCodec
import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.OrigemTracado
import br.com.riobusrj.data.model.PontoGeografico
import br.com.riobusrj.data.model.SegmentoTracado
import br.com.riobusrj.data.model.StatusFonte
import br.com.riobusrj.data.model.TracadoFonte
import br.com.riobusrj.data.model.Veiculo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos

/**
 * Os ônibus aqui têm o formato REAL da origem: sem horário de GPS
 * (`timestampMs = 0`), sem velocidade (`null`) e com a consulta em dia mas
 * marcada `semHorarioGps`. A primeira versão do aviso foi testada com horário e
 * velocidade e, no aparelho, a notificação nunca disparava.
 *
 * Rodovia norte–sul da linha DETRO 415T (empresa 1536, linha interna 161010000):
 * ida sobe (norte), volta desce 20 m a leste, 6 km. Lugar marcado no km 3.
 */
class AvisoDetroTest {

    private val agora = 50_000_000L
    private val latBase = -22.80
    private val lonBase = -43.30
    private val metro = 1.0 / 111_195.0

    private fun lat(norte: Double) = latBase + norte * metro
    private fun lon(leste: Double) = lonBase + leste * metro / cos(Math.toRadians(latBase))

    private val origem = OrigemTracado(TracadoFonte.DETRO, idEmpresa = 1536, idInterno = 161010000)
    private val tracado = listOf(
        SegmentoTracado(origem, "ida", (0..60).map { PontoGeografico(lat(it * 100.0), lonBase) }),
        SegmentoTracado(origem, "volta", (0..60).map { PontoGeografico(lat((60 - it) * 100.0), lon(20.0)) })
    )
    private val linhaId = "D:415T:XEREM-BARRA"
    private val detroSemHorario = mapOf(Fonte.DETRO to StatusFonte(EstadoFonte.FRESH, semHorarioGps = true))

    private fun alerta(norte: Double = 3_000.0, leste: Double = 0.0) = AlertaParada(
        linhaId = linhaId,
        linhaCodigo = "415T",
        stopId = AlertaParada.PREFIXO_LOCAL + "x",
        paradaNome = "Avenida Brasil",
        latitude = lat(norte),
        longitude = lon(leste),
        detroLinhas = listOf("1536:161010000:415T")
    )

    private fun onibus(
        norte: Double,
        rumo: Float?,
        velocidade: Double? = null,
        leste: Double = 0.0,
        idadeRecebidoMs: Long = 20_000,
        rotaId: Long? = 161010000
    ) = Veiculo(
        prefixo = "D1",
        latitude = lat(norte),
        longitude = lon(leste),
        velocidadeKmh = velocidade,
        timestampMs = 0,
        linhaCodigo = "415T",
        fonte = Fonte.DETRO,
        direcaoGraus = rumo,
        rotaId = rotaId,
        recebidoEmMs = agora - idadeRecebidoMs
    )

    private fun avaliar(
        vararg veiculos: Veiculo,
        aviso: AlertaParada = alerta(),
        dentro: Set<String> = emptySet(),
        medias: Map<String, Double> = emptyMap(),
        status: Map<Fonte, StatusFonte> = detroSemHorario
    ) = AlertaChegadaPolicy.avaliar(
        listOf(aviso), veiculos.toList(), dentro, agoraMs = agora, statusFontes = status,
        velocidadesMedias = medias, tracadosDetro = mapOf(linhaId to tracado)
    )

    private fun proximo(bus: Veiculo, usuario: PontoGeografico, marcado: AlertaParada? = alerta()) = proximoOnibus(
        listOf(bus), usuario, emptyMap(), emptyMap(), emptyMap(), agora,
        tracadosDetro = mapOf(linhaId to tracado),
        locaisMarcados = marcado?.let { mapOf(linhaId to it) } ?: emptyMap(),
        chaveDaLinhaDetro = { linhaId }
    )

    @Test
    fun `sem velocidade da origem usa a tipica e avisa a 8 min`() {
        // 2 km a 20 km/h = 6 min: avisa, mesmo com a fonte "stale" por falta de horário.
        val resultado = avaliar(onibus(norte = 1_000.0, rumo = 0f))
        assertEquals(1, resultado.novos.size)
        assertEquals(6, resultado.minutos[alerta().id])
        // 3 km a 20 km/h = 9 min: ainda não.
        assertTrue(avaliar(onibus(norte = 0.0, rumo = 0f)).novos.isEmpty())
    }

    @Test
    fun `com a media real das ultimas posicoes usa ela`() {
        // 3 km a 30 km/h (média) = 6 min.
        val bus = onibus(norte = 0.0, rumo = 0f)
        assertEquals(6, avaliar(bus, medias = mapOf(bus.chave to 30.0)).minutos[alerta().id])
    }

    @Test
    fun `onibus parado longe nao ganha velocidade tipica`() {
        // Média real ~0: parado no terminal a 3 km não avisa.
        val parado = onibus(norte = 0.0, rumo = 0f)
        assertTrue(avaliar(parado, medias = mapOf(parado.chave to 0.5)).novos.isEmpty())
    }

    @Test
    fun `posicao recebida ha mais de 3 min ou fonte com erro nao avisa`() {
        assertTrue(avaliar(onibus(norte = 1_000.0, rumo = 0f, idadeRecebidoMs = 4 * 60_000L)).novos.isEmpty())
        val erro = mapOf(Fonte.DETRO to StatusFonte(EstadoFonte.ERROR))
        assertTrue(avaliar(onibus(norte = 1_000.0, rumo = 0f), status = erro).novos.isEmpty())
    }

    @Test
    fun `onibus que some numa rodada nao faz o aviso repetir`() {
        fun some(status: StatusFonte, vistoHaMs: Long) = AlertaChegadaPolicy.avaliar(
            listOf(alerta()), emptyList(), setOf(alerta().id), agoraMs = agora,
            statusFontes = mapOf(Fonte.DETRO to status),
            vistoDentroEmMsAnterior = mapOf(alerta().id to agora - vistoHaMs)
        ).dentro

        val semHorario = detroSemHorario.getValue(Fonte.DETRO)
        assertEquals(setOf(alerta().id), some(semHorario, 30_000))
        assertTrue(some(semHorario, 3_600_000).isEmpty())
        assertTrue(some(StatusFonte(EstadoFonte.FRESH), 30_000).isEmpty())
    }

    @Test
    fun `onibus no sentido contrario nao avisa`() {
        assertTrue(avaliar(onibus(norte = 2_000.0, rumo = 180f, leste = 20.0)).novos.isEmpty())
    }

    @Test
    fun `onibus que ja passou do lugar nao avisa`() {
        assertTrue(avaliar(onibus(norte = 3_500.0, rumo = 0f)).novos.isEmpty())
    }

    @Test
    fun `sem rumo nao avisa`() {
        assertTrue(avaliar(onibus(norte = 2_000.0, rumo = null)).novos.isEmpty())
    }

    @Test
    fun `outra linha com o mesmo codigo nao avisa`() {
        // P135 de Barra Mansa x P135 de Resende: mesmo código, linha interna diferente.
        assertTrue(avaliar(onibus(norte = 1_000.0, rumo = 0f, rotaId = 999)).novos.isEmpty())
    }

    @Test
    fun `lugar marcado fora do percurso cai no raio com direcao`() {
        // Marcado 1 km a oeste da rodovia: sem traçado útil, vale o raio de 500 m
        // desde que o ônibus esteja indo na direção do lugar.
        val longe = alerta(norte = 3_000.0, leste = -1_000.0)
        val indo = onibus(norte = 3_000.0, rumo = 270f, leste = -600.0)
        val saindo = onibus(norte = 3_000.0, rumo = 90f, leste = -600.0)
        assertEquals(1, avaliar(indo, aviso = longe).novos.size)
        assertTrue(avaliar(saindo, aviso = longe).novos.isEmpty())
    }

    @Test
    fun `cartao usa o lugar marcado`() {
        val achado = proximo(onibus(norte = 0.0, rumo = 0f, velocidade = 30.0), PontoGeografico(lat(2_900.0), lon(-50.0)))
        assertNotNull(achado)
        assertEquals(AlvoProximo.LOCAL_MARCADO, achado!!.alvo)
        assertEquals(6, achado.minutos)
    }

    @Test
    fun `cartao do DETRO aparece mesmo sem velocidade da origem`() {
        // 3 km a 20 km/h (típica) = 9 min, com faixa larga (sem média).
        val achado = proximo(onibus(norte = 0.0, rumo = 0f), PontoGeografico(lat(2_900.0), lon(-50.0)))
        assertEquals(9, achado!!.minutos)
        assertEquals(faixaDeChegada(9, comMedia = false), achado.faixa)
    }

    @Test
    fun `cartao sem lugar marcado usa o percurso perto do usuario`() {
        val bus = onibus(norte = 0.0, rumo = 0f, velocidade = 30.0)
        val perto = proximo(bus, PontoGeografico(lat(1_500.0), lon(-100.0)), marcado = null)
        assertEquals(AlvoProximo.PERCURSO, perto!!.alvo)
        assertEquals(3, perto.minutos)
        assertNull(proximo(bus, PontoGeografico(lat(1_500.0), lon(-2_000.0)), marcado = null))
    }

    @Test
    fun `app fechado consulta as linhas DETRO dos lugares marcados`() {
        val consulta = AlertaSegundoPlanoPolicy.consulta(listOf(alerta()))
        assertFalse(consulta.vazia)
        assertEquals(1, consulta.detro.size)
        assertEquals(1536, consulta.detro[0].idEmpresa)
        assertEquals(161010000L, consulta.detro[0].idInterno)
    }

    @Test
    fun `aviso antigo sem linhas internas continua sendo lido`() {
        val antigo = """[{"linhaId":"S:100","linhaCodigo":"100","stopId":"P1","paradaNome":"Central",""" +
            """"latitude":-22.9,"longitude":-43.19,"raioMetros":500}]"""
        val lidos = AlertasCodec.decodificar(antigo)
        assertEquals(1, lidos.size)
        assertTrue(lidos[0].detroLinhas.isEmpty())
        assertFalse(lidos[0].localMarcado)
        assertEquals(listOf(alerta()), AlertasCodec.decodificar(AlertasCodec.codificar(listOf(alerta()))))
    }

    @Test
    fun `linha interna guardada volta a ser consultavel`() {
        val linha = linhaDetroDoAlerta("1536:161010000:415T")!!
        assertEquals(1536, linha.idEmpresa)
        assertEquals(161010000L, linha.idInterno)
        assertEquals("415T", linha.codigoComercial)
        assertNull(linhaDetroDoAlerta("lixo"))
    }
}
