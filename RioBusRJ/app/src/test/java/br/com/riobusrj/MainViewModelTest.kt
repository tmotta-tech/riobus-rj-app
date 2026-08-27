package br.com.riobusrj

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.model.StatusFonte
import br.com.riobusrj.data.model.FaixaHorarioGtfs
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import br.com.riobusrj.data.repository.FavoritosRepo
import br.com.riobusrj.data.repository.GtfsRepo
import br.com.riobusrj.data.repository.VeiculosRepo
import br.com.riobusrj.ui.MainViewModel
import br.com.riobusrj.util.EstadoRede
import br.com.riobusrj.util.RedeMonitor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    // ---- fakes ----

    private class FakeVeiculos(
        var sppo: List<Veiculo> = emptyList(),
        var sppoError: Throwable? = null,
        var brt: List<Veiculo> = emptyList(),
        var brtError: Throwable? = null
    ) : VeiculosRepo {
        var janelaSppoRecebida: Long = -1
        var sppoChamadas: Int = 0
        var brtChamadas: Int = 0
        var sppoRecebidas: Set<String> = emptySet()
        var sppoStarted: CompletableDeferred<Unit>? = null
        var sppoSuspend: (suspend () -> List<Veiculo>)? = null

        override suspend fun buscarSppo(linhas: Set<String>, janelaSegundos: Long): List<Veiculo> {
            sppoChamadas++
            sppoRecebidas = linhas
            janelaSppoRecebida = janelaSegundos
            sppoStarted?.complete(Unit)
            sppoError?.let { throw it }
            return sppoSuspend?.invoke() ?: sppo
        }

        override suspend fun buscarBrt(linhaFiltro: String?): List<Veiculo> {
            brtChamadas++
            brtError?.let { throw it }
            return brt
        }
    }

    private class FakeGtfs(
        private val paradas: List<ParadaLinhaGtfs> = emptyList(),
        private val frequencias: List<FaixaHorarioGtfs> = emptyList()
    ) : GtfsRepo {
        override suspend fun indiceLocal() = emptyMap<String, String>()
        override suspend fun idadeDias() = 0L
        override suspend fun baixarAtualizar() = emptyMap<String, String>()
        override suspend fun tracadoDaRota(codigo: String) = emptyList<Pair<Double, Double>>()
        override suspend fun paradasDaRota(codigo: String) = paradas
        override suspend fun frequenciasDaRota(codigo: String) = frequencias
    }

    private class FakeFavoritos(
        inicial: List<LinhaSelecionada> = emptyList(),
        private val suspenderHidratacao: Boolean = false
    ) : FavoritosRepo {
        val flow = MutableStateFlow(inicial)
        val hidratacaoIniciada = CompletableDeferred<Unit>()
        val liberarHidratacao = CompletableDeferred<Unit>()
        var registrarSalvamentos = false
        val salvamentos = mutableListOf<List<LinhaSelecionada>>()
        var suspenderPrimeiroSalvamento = false
        var falharPrimeiroSalvamento = false
        val primeiroSalvamentoIniciado = CompletableDeferred<Unit>()
        val liberarPrimeiroSalvamento = CompletableDeferred<Unit>()
        private var tentativasDeSalvamento = 0
        override val favoritos: Flow<List<LinhaSelecionada>> = if (suspenderHidratacao) {
            kotlinx.coroutines.flow.flow {
                hidratacaoIniciada.complete(Unit)
                liberarHidratacao.await()
                emit(flow.value)
            }
        } else {
            flow
        }
        override val tema = MutableStateFlow("auto")
        override val ocultarInativos = MutableStateFlow(false)
        override val intervaloAtualizacaoSegundos = MutableStateFlow(15)
        override suspend fun salvar(linhas: List<LinhaSelecionada>) {
            val tentativa = tentativasDeSalvamento++
            if (suspenderPrimeiroSalvamento && tentativa == 0) {
                primeiroSalvamentoIniciado.complete(Unit)
                liberarPrimeiroSalvamento.await()
            }
            if (falharPrimeiroSalvamento && tentativa == 0) throw IllegalStateException("falha de teste")
            if (registrarSalvamentos) salvamentos += linhas.toList()
            flow.value = linhas
        }
        override suspend fun salvarTema(tema: String) { this.tema.value = tema }
        override suspend fun salvarOcultarInativos(valor: Boolean) { this.ocultarInativos.value = valor }
        override suspend fun salvarIntervaloAtualizacao(segundos: Int) { intervaloAtualizacaoSegundos.value = segundos }
    }

    private class FakeRede : RedeMonitor {
        override val estado = MutableStateFlow(EstadoRede(conectado = true, medida = false))
    }

    private var relogio = 1_000_000_000_000L

    private fun vm(
        veiculos: FakeVeiculos = FakeVeiculos(),
        favoritos: FakeFavoritos = FakeFavoritos(),
        gtfs: GtfsRepo = FakeGtfs()
    ) = MainViewModel(veiculos, gtfs, favoritos, FakeRede()) { relogio }

    private fun sppoVeiculo(prefixo: String, linha: String = "100", recebido: Long = relogio) =
        Veiculo(prefixo, -22.9, -43.2, 20.0, relogio, linha, fonte = Fonte.SPPO, recebidoEmMs = recebido)

    private fun brtVeiculo(prefixo: String, linha: String = "10") =
        Veiculo(prefixo, -22.9, -43.2, 20.0, relogio, linha, fonte = Fonte.BRT, recebidoEmMs = relogio)

    // ---- testes ----

    @Test
    fun `abrir guia da linha carrega paradas e frequencias do GTFS`() = runTest {
        val parada = ParadaLinhaGtfs("P1", "Central", -22.9, -43.19, 0, 0, "Candelária", 21_600)
        val faixa = FaixaHorarioGtfs(0, "Candelária", 21_600, 32_400, 600)
        val linha = LinhaSelecionada.Sppo("100")
        val m = vm(
            favoritos = FakeFavoritos(listOf(linha)),
            gtfs = FakeGtfs(listOf(parada), listOf(faixa))
        )
        advanceUntilIdle()

        m.abrirGuiaLinha(linha)
        advanceUntilIdle()

        assertEquals(linha.chaveId, m.state.value.linhaGuiaId)
        assertEquals(listOf(parada), m.state.value.paradasGuia)
        assertEquals(listOf(faixa), m.state.value.frequenciasGuia)
    }

    @Test
    fun `deep link adiciona linha sem remover uma selecao existente`() = runTest {
        val existente = LinhaSelecionada.Sppo("100")
        val m = vm(favoritos = FakeFavoritos(listOf(existente)))
        advanceUntilIdle()

        assertTrue(m.aplicarDeepLink("riobusrj://linha/sppo/415"))
        advanceUntilIdle()

        assertEquals(listOf(existente, LinhaSelecionada.Sppo("415")), m.state.value.selecionadas)
    }

    @Test
    fun `expira veiculo que sumiu das respostas ha mais de 10 min`() = runTest {
        // 1ª rodada: A1 presente
        val v = FakeVeiculos(sppo = listOf(sppoVeiculo("A1")))
        val m = vm(veiculos = v, favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"))))
        advanceUntilIdle()
        m.atualizarAgora(); advanceUntilIdle()
        assertEquals(1, m.state.value.veiculos.size)

        // 2ª rodada 11 min depois, SEM A1 → deve expirar
        relogio += 11 * 60_000
        v.sppo = emptyList()
        m.atualizarAgora(); advanceUntilIdle()
        assertTrue(m.state.value.veiculos.isEmpty())
    }

    @Test
    fun `linha ausente em resposta SPPO valida preserva ultimo ping ate expirar`() = runTest {
        var chamada = 0
        val v = FakeVeiculos()
        v.sppoSuspend = { if (chamada++ == 0) listOf(sppoVeiculo("A1")) else emptyList() }
        val m = vm(veiculos = v, favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"))))
        advanceUntilIdle()

        m.atualizarAgora(); advanceUntilIdle()
        assertEquals(listOf("A1"), m.state.value.veiculos.values.map { it.prefixo })

        m.atualizarAgora(); advanceUntilIdle()
        assertEquals(listOf("A1"), m.state.value.veiculos.values.map { it.prefixo })

        relogio += 11 * 60_000
        m.atualizarAgora(); advanceUntilIdle()
        assertTrue(m.state.value.veiculos.isEmpty())
    }

    @Test
    fun `falha SPPO preserva veiculo ausente na resposta seguinte`() = runTest {
        var chamada = 0
        val v = FakeVeiculos()
        v.sppoSuspend = {
            if (chamada++ == 0) listOf(sppoVeiculo("A1"))
            else throw IllegalStateException("SPPO fora")
        }
        val m = vm(veiculos = v, favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"))))
        advanceUntilIdle()

        m.atualizarAgora(); advanceUntilIdle()
        m.atualizarAgora(); advanceUntilIdle()

        assertEquals(listOf("A1"), m.state.value.veiculos.values.map { it.prefixo })
    }

    @Test
    fun `SPPO sem rumo nativo nao deriva direcao por duas posicoes`() = runTest {
        var chamada = 0
        val v = FakeVeiculos()
        v.sppoSuspend = {
            if (chamada++ == 0) {
                listOf(Veiculo("A1", -22.9000, -43.2000, 20.0, relogio, "100", fonte = Fonte.SPPO))
            } else {
                listOf(Veiculo("A1", -22.9010, -43.2000, 20.0, relogio, "100", fonte = Fonte.SPPO))
            }
        }
        val m = vm(veiculos = v, favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"))))
        advanceUntilIdle()

        m.atualizarAgora(); advanceUntilIdle()
        m.atualizarAgora(); advanceUntilIdle()

        val atualizado = m.state.value.veiculos.getValue("SPPO:A1")
        assertEquals(null, atualizado.direcaoGraus)
        assertEquals(relogio, atualizado.paradoDesdeMs)
    }

    @Test
    fun `SPPO usa rumo nativo desde a primeira atualizacao`() = runTest {
        val v = FakeVeiculos(
            sppo = listOf(
                Veiculo(
                    "NATIVO", -22.9000, -43.2000, 20.0, relogio, "100",
                    fonte = Fonte.SPPO, direcaoGraus = 123.5f
                )
            )
        )
        val m = vm(veiculos = v, favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"))))
        advanceUntilIdle()

        m.atualizarAgora(); advanceUntilIdle()

        assertEquals(123.5f, m.state.value.veiculos.getValue("SPPO:NATIVO").direcaoGraus)
    }

    @Test
    fun `desmarcar linha remove seus veiculos do mapa`() = runTest {
        val v = FakeVeiculos(sppo = listOf(sppoVeiculo("A1")))
        val fav = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100")))
        val m = vm(veiculos = v, favoritos = fav)
        advanceUntilIdle()
        m.atualizarAgora(); advanceUntilIdle()
        assertEquals(1, m.state.value.veiculos.size)

        m.alternarLinha(LinhaSelecionada.Sppo("100")); advanceUntilIdle()
        assertTrue(m.state.value.selecionadas.isEmpty())
        assertTrue(m.state.value.veiculos.isEmpty())
    }

    @Test
    fun `rapid toggles persist each captured snapshot`() = runTest(main.dispatcher) {
        val favoritos = FakeFavoritos().apply { registrarSalvamentos = true }
        val m = vm(favoritos = favoritos)
        advanceUntilIdle()

        m.alternarLinha(LinhaSelecionada.Sppo("100"))
        m.alternarLinha(LinhaSelecionada.Sppo("200"))
        advanceUntilIdle()

        assertEquals(
            listOf(listOf("S:100"), listOf("S:100", "S:200")),
            favoritos.salvamentos.map { lista -> lista.map { it.chaveId } }
        )
    }

    @Test
    fun `favorite saves finish in toggle order when the first save suspends`() = runTest(main.dispatcher) {
        val favoritos = FakeFavoritos().apply {
            registrarSalvamentos = true
            suspenderPrimeiroSalvamento = true
        }
        val m = vm(favoritos = favoritos)
        advanceUntilIdle()

        m.alternarLinha(LinhaSelecionada.Sppo("100"))
        runCurrent()
        assertTrue(favoritos.primeiroSalvamentoIniciado.isCompleted)
        m.alternarLinha(LinhaSelecionada.Sppo("200"))
        runCurrent()
        assertTrue(favoritos.salvamentos.isEmpty())

        favoritos.liberarPrimeiroSalvamento.complete(Unit)
        advanceUntilIdle()

        assertEquals(
            listOf(listOf("S:100"), listOf("S:100", "S:200")),
            favoritos.salvamentos.map { lista -> lista.map { it.chaveId } }
        )
        assertEquals(listOf("S:100", "S:200"), favoritos.flow.value.map { it.chaveId })
    }

    @Test
    fun `favorite save after a common failure persists the latest snapshot`() = runTest(main.dispatcher) {
        val favoritos = FakeFavoritos().apply {
            registrarSalvamentos = true
            falharPrimeiroSalvamento = true
        }
        val m = vm(favoritos = favoritos)
        advanceUntilIdle()

        m.alternarLinha(LinhaSelecionada.Sppo("100"))
        m.alternarLinha(LinhaSelecionada.Sppo("200"))
        advanceUntilIdle()

        assertEquals(listOf(listOf("S:100", "S:200")), favoritos.salvamentos.map { lista -> lista.map { it.chaveId } })
        assertEquals(listOf("S:100", "S:200"), favoritos.flow.value.map { it.chaveId })
    }

    @Test
    fun `janela SPPO cresce apos gap de tempo`() = runTest {
        val v = FakeVeiculos(sppo = listOf(sppoVeiculo("A1")))
        val m = vm(veiculos = v, favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"))))
        advanceUntilIdle()
        m.atualizarAgora(); advanceUntilIdle()
        assertEquals(60, v.janelaSppoRecebida) // 1ª chamada: janela mínima

        relogio += 5 * 60_000
        m.atualizarAgora(); advanceUntilIdle()
        // após o backoff, a janela alcança o teto de cinco minutos
        assertEquals(300, v.janelaSppoRecebida)
    }

    @Test
    fun `resposta vazia sem falhas e vazio valido, nao erro`() = runTest {
        // Fora do horario de operacao: o Worker responde 200 sem veiculos.
        // Isso NAO pode ligar o aviso de falha nem impedir o carimbo de hora.
        val v = FakeVeiculos()
        val m = vm(veiculos = v, favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"))))
        advanceUntilIdle()

        m.atualizarAgora(); advanceUntilIdle()

        assertEquals(EstadoFonte.EMPTY, m.state.value.statusFontes.getValue(Fonte.SPPO).estado)
        assertEquals(null, m.state.value.erro)
        assertEquals(relogio, m.state.value.ultimaAtualizacaoMs)
    }

    @Test
    fun `remover linha filtrada pelo fluxo real limpa o filtro`() = runTest {
        val linha = LinhaSelecionada.Sppo("100")
        val favoritos = FakeFavoritos(listOf(linha, LinhaSelecionada.Sppo("200")))
        val m = vm(favoritos = favoritos)
        advanceUntilIdle()

        m.definirFiltroLinha(linha)
        assertEquals(linha.chaveId, m.state.value.filtroLinhaId)

        m.alternarLinha(linha)
        advanceUntilIdle()

        assertEquals(null, m.state.value.filtroLinhaId)
        assertTrue(m.state.value.selecionadas.none { it.chaveId == linha.chaveId })
    }
}
