package br.com.riobusrj

import br.com.riobusrj.data.model.FuncoesRemotas
import br.com.riobusrj.data.local.RetratoFrota
import br.com.riobusrj.data.local.RetratoFrotaRepo
import br.com.riobusrj.data.local.RetratoFrotaVazio
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.LinhaDetro
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.model.ResultadoWorker
import br.com.riobusrj.data.model.StatusFonte
import br.com.riobusrj.data.model.FaixaHorarioGtfs
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import br.com.riobusrj.data.model.AppConfigRemota
import br.com.riobusrj.data.repository.CatalogoRepo
import br.com.riobusrj.data.repository.FavoritosRepo
import br.com.riobusrj.data.repository.GtfsRepo
import br.com.riobusrj.data.repository.ResultadoVerificacaoGtfs
import br.com.riobusrj.data.repository.VeiculosRepo
import br.com.riobusrj.ui.MensagemUi
import br.com.riobusrj.ui.MainViewModel
import br.com.riobusrj.ui.paraMapa
import br.com.riobusrj.util.EstadoRede
import br.com.riobusrj.util.RedeMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import br.com.riobusrj.ui.paraGuia
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    @Test
    fun `tracados ficam ligados por padrao no armazenamento`() = runTest {
        assertTrue(FakeFavoritos().tracadosAtivos.first())
    }

    @Test
    fun `transito fica desligado por padrao no armazenamento`() = runTest {
        assertFalse(FakeFavoritos().transitoAtivo.first())
    }

    // ---- fakes ----

    private class FakeVeiculos(
        var viaWorker: (() -> ResultadoWorker)? = null,
        var viaWorkerSuspend: (suspend () -> ResultadoWorker)? = null,
        var sppo: List<Veiculo> = emptyList(),
        var sppoError: Throwable? = null,
        var brt: List<Veiculo> = emptyList(),
        var detro: List<Veiculo> = emptyList(),
        var config: AppConfigRemota? = null
    ) : VeiculosRepo {
        var simularRepositorioRealEmLoteVazio = false
        var janelaSppoRecebida: Long = -1
        var detroRecebidas: List<LinhaDetro> = emptyList()
        var workerChamadas: Int = 0
        var sppoChamadas: Int = 0
        var sppoRecebidas: Set<String> = emptySet()
        var brtRecebidas: Set<String> = emptySet()
        var configChamadas: Int = 0
        var workerStarted: CompletableDeferred<Unit>? = null
        override suspend fun buscarViaWorker(
            sppoCodigos: Set<String>, brtTodos: Boolean,
            brtCodigos: Set<String>, detroLinhas: List<LinhaDetro>
        ): ResultadoWorker {
            if (simularRepositorioRealEmLoteVazio &&
                sppoCodigos.isEmpty() && !brtTodos && brtCodigos.isEmpty() && detroLinhas.isEmpty()
            ) return ResultadoWorker(emptyList(), emptyList())
            workerChamadas++
            sppoRecebidas = sppoCodigos
            brtRecebidas = brtCodigos
            detroRecebidas = detroLinhas
            workerStarted?.complete(Unit)
            return viaWorkerSuspend?.invoke() ?: viaWorker?.invoke()
                ?: throw RuntimeException("worker off")
        }
        override suspend fun buscarDetro(linha: LinhaDetro) = detro
        override suspend fun buscarSppo(linhas: Set<String>, janelaSegundos: Long): List<Veiculo> {
            sppoChamadas++
            sppoError?.let { throw it }
            janelaSppoRecebida = janelaSegundos; return sppo
        }
        override suspend fun buscarBrt(linhaFiltro: String?) = brt
        override suspend fun buscarConfigApp(): AppConfigRemota? {
            configChamadas++
            return config
        }
    }

    private class FakeCatalogo(
        var cat: List<LinhaDetro> = emptyList(),
        var obterSuspend: (suspend () -> List<LinhaDetro>)? = null
    ) : CatalogoRepo {
        override suspend fun obterCatalogo(forcarRede: Boolean) = obterSuspend?.invoke() ?: cat
        override suspend fun cacheVencido() = false
    }

    private class FakeGtfs(
        var paradas: List<ParadaLinhaGtfs> = emptyList(),
        private val frequencias: List<FaixaHorarioGtfs> = emptyList(),
        var deveVerificarValor: Boolean = false,
        var idadeDiasValor: Long? = 0L,
        var resultadoVerificacao: ResultadoVerificacaoGtfs = ResultadoVerificacaoGtfs(emptyMap(), modificado = true),
        var erroVerificacao: Throwable? = null,
        var tracado: List<Pair<Double, Double>> = emptyList(),
        var tracadosSentido: Map<Int, List<Pair<Double, Double>>> = emptyMap(),
        var aoVerificar: (() -> Unit)? = null,
        private val vencidaEm: Int? = null
    ) : GtfsRepo {
        var verificarChamadas = 0
        var deveVerificarChamadas = 0
        override suspend fun indiceLocal() = emptyMap<String, String>()
        override suspend fun idadeDias() = idadeDiasValor
        override suspend fun baixarAtualizar() = emptyMap<String, String>()
        override suspend fun tracadoDaRota(codigo: String) = tracado
        override suspend fun tracadosPorSentido(codigo: String) = tracadosSentido
        override suspend fun paradasDaRota(codigo: String) = paradas
        override suspend fun frequenciasDaRota(codigo: String) = frequencias
        override suspend fun programacaoVencidaEm() = vencidaEm
        override suspend fun deveVerificar(maxAgeDias: Long): Boolean {
            deveVerificarChamadas++
            return deveVerificarValor
        }
        override suspend fun verificarEAtualizar(): ResultadoVerificacaoGtfs {
            verificarChamadas++
            erroVerificacao?.let { throw it }
            aoVerificar?.invoke()
            return resultadoVerificacao
        }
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
        override val configRemotaSalva = MutableStateFlow<String?>(null)
        override suspend fun salvarConfigRemota(json: String) { configRemotaSalva.value = json }
    }

    private class FakeRede(medida: Boolean = false) : RedeMonitor {
        override val estado = MutableStateFlow(EstadoRede(conectado = true, medida = medida))
    }

    private var relogio = 1_000_000_000_000L

    private fun vm(
        veiculos: FakeVeiculos = FakeVeiculos(),
        catalogo: CatalogoRepo = FakeCatalogo(),
        favoritos: FakeFavoritos = FakeFavoritos(),
        gtfs: GtfsRepo = FakeGtfs(),
        retrato: RetratoFrotaRepo = RetratoFrotaVazio,
        rede: RedeMonitor = FakeRede()
    ) = MainViewModel(
        veiculos, catalogo, gtfs, favoritos, rede, retratoFrota = retrato, workerHabilitado = true,
        calculo = Dispatchers.Main
    ) { relogio }

    /** Retrato em memória: o que o ViewModel grava ao parar é o que ele lê ao abrir. */
    private class RetratoEmMemoria(var retrato: RetratoFrota? = null) : RetratoFrotaRepo {
        override suspend fun salvar(veiculos: Collection<Veiculo>, agoraMs: Long) {
            retrato = RetratoFrota(agoraMs, veiculos.toList())
        }
        override suspend fun ler(): RetratoFrota? = retrato
    }

    private fun sppoVeiculo(prefixo: String, linha: String = "100", recebido: Long = relogio) =
        Veiculo(prefixo, -22.9, -43.2, 20.0, relogio, linha, fonte = Fonte.SPPO, recebidoEmMs = recebido)

    private fun brtVeiculo(prefixo: String, linha: String = "10") =
        Veiculo(prefixo, -22.9, -43.2, 20.0, relogio, linha, fonte = Fonte.BRT, recebidoEmMs = relogio)

    // ---- testes ----

    @Test
    fun `abre com o retrato salvo das linhas selecionadas antes da primeira consulta`() = runTest {
        val retrato = RetratoEmMemoria(RetratoFrota(relogio, listOf(
            sppoVeiculo("A1", recebido = relogio - 5 * 60_000),
            sppoVeiculo("OUTRA", linha = "999"),
            sppoVeiculo("VELHO", recebido = relogio - 61 * 60_000).copy(timestampMs = relogio - 61 * 60_000)
        )))
        val m = vm(favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"))), retrato = retrato)
        advanceUntilIdle()

        assertEquals(listOf("A1"), m.state.value.veiculos.values.map { it.prefixo })
    }

    @Test
    fun `ao voltar ao mapa incorpora posicoes mais novas gravadas em segundo plano`() = runTest {
        val retrato = RetratoEmMemoria()
        val v = FakeVeiculos(viaWorker = { ResultadoWorker(listOf(sppoVeiculo("A1")), emptyList()) })
        val m = vm(veiculos = v, favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"))), retrato = retrato)
        advanceUntilIdle()
        m.atualizarAgora(); advanceUntilIdle()
        m.pararPolling(); advanceUntilIdle()

        // O serviço de 3 min gravou uma posição 60 s mais nova enquanto o app estava fora.
        val maisNovo = sppoVeiculo("A1").copy(timestampMs = relogio + 60_000, latitude = -22.95)
        retrato.retrato = RetratoFrota(relogio + 60_000, listOf(maisNovo))
        v.viaWorker = { ResultadoWorker(emptyList(), emptyList()) }
        m.iniciarPolling(); runCurrent()
        m.pararPolling()

        assertEquals(-22.95, m.state.value.veiculos.values.single().latitude, 0.0)
    }

    @Test
    fun `parar o mapa grava a frota que estava na tela`() = runTest {
        val retrato = RetratoEmMemoria()
        val v = FakeVeiculos(sppo = listOf(sppoVeiculo("A1")))
        val m = vm(veiculos = v, favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"))), retrato = retrato)
        advanceUntilIdle()
        m.atualizarAgora(); advanceUntilIdle()

        m.pararPolling(); advanceUntilIdle()
        assertEquals(listOf("A1"), retrato.retrato?.veiculos?.map { it.prefixo })
    }

    @Test
    fun `config remota ajusta operacao e nao consulta fonte desabilitada`() = runTest {
        val v = FakeVeiculos(
            viaWorker = { ResultadoWorker(emptyList(), emptyList()) },
            config = AppConfigRemota(
                intervaloMinimoSegundos = 30,
                gtfsMaxAgeDias = 14,
                fontesHabilitadas = setOf(Fonte.SPPO),
                mensagem = "BRT em manutenção"
            )
        )
        val m = vm(
            veiculos = v,
            favoritos = FakeFavoritos(listOf(
                LinhaSelecionada.Sppo("100"),
                LinhaSelecionada.Brt("50")
            ))
        )

        advanceUntilIdle()
        assertEquals(1, v.configChamadas)
        assertEquals(30, m.state.value.intervaloMinimoRemotoSegundos)
        assertEquals(14L, m.state.value.gtfsMaxAgeDias)
        assertEquals(setOf(Fonte.SPPO), m.state.value.fontesHabilitadas)
        assertEquals("BRT em manutenção", m.state.value.mensagemOperacional)

        m.atualizarAgora()
        advanceUntilIdle()
        assertEquals(setOf("100"), v.sppoRecebidas)
        assertTrue(v.brtRecebidas.isEmpty())
    }

    @Test
    fun `config remota boa fica guardada e vale quando o servidor nao responde`() = runTest {
        val favoritos = FakeFavoritos()
        val desligada = AppConfigRemota(versaoMinima = 99, funcoes = FuncoesRemotas(projecaoTracado = false))
        vm(veiculos = FakeVeiculos(config = desligada), favoritos = favoritos)
        advanceUntilIdle()
        assertNotNull(favoritos.configRemotaSalva.value)

        // Próxima abertura, sem resposta do /config: a função segue desligada.
        val m = vm(veiculos = FakeVeiculos(config = null), favoritos = favoritos)
        advanceUntilIdle()
        assertFalse(m.state.value.projecaoTracadoRemota)
        assertEquals(99, m.state.value.versaoMinimaRemota)
        assertFalse(m.state.value.paraMapa().projecaoTracado)
    }

    @Test
    fun `worker popula veiculos no mapa`() = runTest {
        val v = FakeVeiculos(viaWorker = { ResultadoWorker(listOf(sppoVeiculo("A1")), emptyList()) })
        val m = vm(veiculos = v, favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"))))
        advanceUntilIdle()
        m.atualizarAgora(); advanceUntilIdle()
        assertEquals(1, m.state.value.veiculos.size)
        assertEquals("A1", m.state.value.veiculos.values.first().prefixo)
    }

    @Test
    fun `abrir guia da linha carrega paradas e frequencias do GTFS`() = runTest {
        val parada = ParadaLinhaGtfs("P1", "Central", -22.9, -43.19, 0, 0, "Candelária", 21_600)
        val faixa = FaixaHorarioGtfs(0, "Candelária", 21_600, 32_400, 600)
        val linha = LinhaSelecionada.Sppo("100")
        val m = vm(
            favoritos = FakeFavoritos(listOf(linha)),
            gtfs = FakeGtfs(listOf(parada), listOf(faixa), vencidaEm = 20261231)
        )
        advanceUntilIdle()

        m.abrirGuiaLinha(linha)
        advanceUntilIdle()

        assertEquals(linha.chaveId, m.state.value.linhaGuiaId)
        assertEquals(listOf(parada), m.state.value.paradasGuia)
        assertEquals(listOf(faixa), m.state.value.frequenciasGuia)
        assertEquals(20261231, m.state.value.paraGuia().programacaoVencidaEm)
    }

    @Test
    fun `avisos com app fechado so seguem para o servico quando a opcao esta ligada`() = runTest {
        val parada = ParadaLinhaGtfs("P1", "Central", -22.9, -43.19, 0, 0, "Candelária", 21_600)
        val linha = LinhaSelecionada.Sppo("100")
        val m = vm(favoritos = FakeFavoritos(listOf(linha)), gtfs = FakeGtfs(listOf(parada)))
        advanceUntilIdle()
        m.abrirGuiaLinha(linha)
        advanceUntilIdle()
        m.alternarAlertaParada(parada)
        advanceUntilIdle()

        assertNull(m.alertasParaSegundoPlano())

        m.definirAvisosSegundoPlano(true)
        advanceUntilIdle()
        assertNotNull(m.alertasParaSegundoPlano())

        m.definirAvisosSegundoPlano(false)
        advanceUntilIdle()
        assertNull(m.alertasParaSegundoPlano())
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
    fun `worker fora cai para APIs diretas`() = runTest {
        val v = FakeVeiculos(sppo = listOf(sppoVeiculo("B1"))) // viaWorker lança
        val m = vm(veiculos = v, favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"))))
        advanceUntilIdle()
        m.atualizarAgora(); advanceUntilIdle()
        assertEquals(1, m.state.value.veiculos.size) // veio do fallback SPPO direto
    }

    @Test
    fun `expira veiculo que sumiu das respostas ha mais de 60 min`() = runTest {
        // 1ª rodada: A1 presente
        val v = FakeVeiculos(sppo = listOf(sppoVeiculo("A1")))
        val m = vm(veiculos = v, favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"))))
        advanceUntilIdle()
        m.atualizarAgora(); advanceUntilIdle()
        assertEquals(1, m.state.value.veiculos.size)

        // 2ª rodada 61 min depois, SEM A1 → deve expirar
        relogio += 61 * 60_000
        v.sppo = emptyList()
        m.atualizarAgora(); advanceUntilIdle()
        assertTrue(m.state.value.veiculos.isEmpty())
    }

    @Test
    fun `linha ausente em resposta SPPO valida preserva ultimo ping ate expirar`() = runTest {
        var chamada = 0
        val v = FakeVeiculos(viaWorker = {
            if (chamada++ == 0) ResultadoWorker(listOf(sppoVeiculo("A1")), emptyList())
            else ResultadoWorker(emptyList(), emptyList())
        })
        val m = vm(veiculos = v, favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"))))
        advanceUntilIdle()

        m.atualizarAgora(); advanceUntilIdle()
        assertEquals(listOf("A1"), m.state.value.veiculos.values.map { it.prefixo })

        m.atualizarAgora(); advanceUntilIdle()
        assertEquals(listOf("A1"), m.state.value.veiculos.values.map { it.prefixo })

        relogio += 61 * 60_000
        m.atualizarAgora(); advanceUntilIdle()
        assertTrue(m.state.value.veiculos.isEmpty())
    }

    @Test
    fun `falha SPPO preserva veiculo ausente na resposta seguinte`() = runTest {
        var chamada = 0
        val v = FakeVeiculos(viaWorker = {
            if (chamada++ == 0) ResultadoWorker(listOf(sppoVeiculo("A1")), emptyList())
            else ResultadoWorker(emptyList(), listOf("Falha na fonte SPPO"))
        }, sppoError = IllegalStateException("SPPO fora"))
        val m = vm(veiculos = v, favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"))))
        advanceUntilIdle()

        m.atualizarAgora(); advanceUntilIdle()
        m.atualizarAgora(); advanceUntilIdle()

        assertEquals(listOf("A1"), m.state.value.veiculos.values.map { it.prefixo })
    }

    @Test
    fun `falha parcial SPPO tenta direto uma vez e respeita backoff de cinco minutos`() = runTest {
        val v = FakeVeiculos(
            viaWorker = { ResultadoWorker(emptyList(), listOf("Falha na fonte SPPO")) },
            sppo = listOf(sppoVeiculo("DIRETO"))
        )
        val m = vm(veiculos = v, favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"))))
        advanceUntilIdle()

        m.atualizarAgora(); advanceUntilIdle()
        assertEquals(listOf("DIRETO"), m.state.value.veiculos.values.map { it.prefixo })
        assertEquals(1, v.sppoChamadas)

        m.atualizarAgora(); advanceUntilIdle()
        assertEquals(1, v.sppoChamadas)

        relogio += 5 * 60_000
        m.atualizarAgora(); advanceUntilIdle()
        assertEquals(2, v.sppoChamadas)
    }

    @Test
    fun `snapshot stale do worker permanece no mapa sem acionar fallback direto`() = runTest {
        val observadoEm = relogio - 4 * 60_000
        val stale = sppoVeiculo("STALE", recebido = observadoEm)
        val v = FakeVeiculos(viaWorker = {
            ResultadoWorker(
                veiculos = listOf(stale),
                falhas = emptyList(),
                statusFontes = mapOf(
                    Fonte.SPPO to StatusFonte(EstadoFonte.STALE, observadoEm, 1)
                )
            )
        })
        val m = vm(veiculos = v, favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"))))
        advanceUntilIdle()

        m.atualizarAgora(); advanceUntilIdle()

        assertEquals(listOf("STALE"), m.state.value.veiculos.values.map { it.prefixo })
        assertEquals(EstadoFonte.STALE, m.state.value.statusFontes.getValue(Fonte.SPPO).estado)
        assertEquals(0, v.sppoChamadas)
        assertEquals(null, m.state.value.erro)
    }

    @Test
    fun `SPPO sem rumo nativo nao deriva direcao por duas posicoes`() = runTest {
        var chamada = 0
        val v = FakeVeiculos(viaWorker = {
            if (chamada++ == 0) {
                ResultadoWorker(listOf(
                    Veiculo("A1", -22.9000, -43.2000, 20.0, relogio, "100", fonte = Fonte.SPPO)
                ), emptyList())
            } else {
                ResultadoWorker(listOf(
                    Veiculo("A1", -22.9010, -43.2000, 20.0, relogio, "100", fonte = Fonte.SPPO)
                ), emptyList())
            }
        })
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
        val v = FakeVeiculos(viaWorker = {
            ResultadoWorker(listOf(
                Veiculo(
                    "NATIVO", -22.9000, -43.2000, 20.0, relogio, "100",
                    fonte = Fonte.SPPO, direcaoGraus = 123.5f
                )
            ), emptyList())
        })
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
    fun `response cannot restore vehicle after line is removed`() = runTest(main.dispatcher) {
        val response = CompletableDeferred<ResultadoWorker>()
        val workerStarted = CompletableDeferred<Unit>()
        val repo = FakeVeiculos(viaWorkerSuspend = { response.await() }).also {
            it.workerStarted = workerStarted
        }
        val m = vm(repo, favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"))))
        advanceUntilIdle()

        assertTrue(m.atualizarAgora())
        runCurrent()
        assertTrue(workerStarted.isCompleted)
        m.alternarLinha(LinhaSelecionada.Sppo("100"))
        response.complete(ResultadoWorker(listOf(sppoVeiculo("A1")), emptyList()))
        advanceUntilIdle()

        assertTrue(m.state.value.selecionadas.isEmpty())
        assertTrue(m.state.value.veiculos.isEmpty())
    }

    @Test
    fun `stale SPPO response does not shrink a later direct query window`() = runTest(main.dispatcher) {
        val response = CompletableDeferred<ResultadoWorker>()
        val workerStarted = CompletableDeferred<Unit>()
        val repo = FakeVeiculos(viaWorkerSuspend = { response.await() }).also {
            it.workerStarted = workerStarted
        }
        val m = vm(repo, favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"))))
        advanceUntilIdle()

        assertTrue(m.atualizarAgora())
        runCurrent()
        assertTrue(workerStarted.isCompleted)
        m.alternarLinha(LinhaSelecionada.Sppo("100"))
        response.complete(ResultadoWorker(listOf(sppoVeiculo("A1")), emptyList()))
        advanceUntilIdle()

        relogio += 120_000
        repo.viaWorkerSuspend = null
        m.alternarLinha(LinhaSelecionada.Sppo("100"))
        advanceUntilIdle()

        assertEquals(60, repo.janelaSppoRecebida)
    }

    @Test
    fun `removing one source keeps the selected source result and terminal state`() = runTest(main.dispatcher) {
        val response = CompletableDeferred<ResultadoWorker>()
        val workerStarted = CompletableDeferred<Unit>()
        val repo = FakeVeiculos(viaWorkerSuspend = { response.await() }).also {
            it.workerStarted = workerStarted
        }
        val m = vm(
            repo,
            favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"), LinhaSelecionada.Brt("10")))
        )
        advanceUntilIdle()

        assertTrue(m.atualizarAgora())
        runCurrent()
        assertTrue(workerStarted.isCompleted)
        m.alternarLinha(LinhaSelecionada.Sppo("100"))
        response.complete(ResultadoWorker(
            listOf(sppoVeiculo("A1"), brtVeiculo("B1")),
            listOf("SPPO: upstream HTTP 502"),
            statusFontes = mapOf(
                Fonte.SPPO to StatusFonte(EstadoFonte.ERROR),
                Fonte.BRT to StatusFonte(EstadoFonte.FRESH, relogio, 1)
            )
        ))
        advanceUntilIdle()

        assertEquals(listOf("B:10"), m.state.value.selecionadas.map { it.chaveId })
        assertEquals(listOf("B1"), m.state.value.veiculos.values.map { it.prefixo })
        assertEquals(relogio, m.state.value.ultimaAtualizacaoMs)
        assertEquals(null, m.state.value.erro)
        assertFalse(m.state.value.atualizando)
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
    fun `toggle waits for hydration and migrated save without losing selection`() = runTest(main.dispatcher) {
        val detro = LinhaSelecionada.Detro("417T", "Xerem")
        val favoritos = FakeFavoritos(
            inicial = listOf(detro, LinhaSelecionada.Sppo("417T")),
            suspenderHidratacao = true
        ).apply {
            registrarSalvamentos = true
            suspenderPrimeiroSalvamento = true
        }
        val veiculos = FakeVeiculos(viaWorker = { ResultadoWorker(emptyList(), emptyList()) })
        val m = vm(veiculos = veiculos, favoritos = favoritos)
        runCurrent()
        assertTrue(favoritos.hidratacaoIniciada.isCompleted)

        m.alternarLinha(LinhaSelecionada.Sppo("100"))
        runCurrent()
        assertEquals(0, veiculos.workerChamadas)

        favoritos.liberarHidratacao.complete(Unit)
        runCurrent()
        assertTrue(favoritos.primeiroSalvamentoIniciado.isCompleted)
        assertEquals(0, veiculos.workerChamadas)

        favoritos.liberarPrimeiroSalvamento.complete(Unit)
        advanceUntilIdle()

        val esperada = listOf(detro.chaveId, "S:100")
        assertEquals(esperada, m.state.value.selecionadas.map { it.chaveId })
        assertEquals(
            listOf(listOf(detro.chaveId), esperada),
            favoritos.salvamentos.map { lista -> lista.map { it.chaveId } }
        )
        assertEquals(setOf("100"), veiculos.sppoRecebidas)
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
    fun `alternarLinha dedupe pela identidade da rota`() = runTest {
        val m = vm()
        advanceUntilIdle()
        m.alternarLinha(LinhaSelecionada.Detro("415T", "Caxias - Barra")); advanceUntilIdle()
        // origem/destino invertidos continuam representando a mesma rota
        m.alternarLinha(LinhaSelecionada.Detro("415T", "Barra - Caxias")); advanceUntilIdle()
        assertEquals(0, m.state.value.selecionadas.size) // segundo toque REMOVE (mesma chaveId)
    }

    @Test
    fun `mesma linha detro alimentada por empresas diferentes consulta todas`() = runTest {
        val cat = listOf(
            LinhaDetro(1, 1319, "415T", "415T ROTA A", ""),
            LinhaDetro(2, 1536, "415T", "415T ROTA A", "")
        )
        val veiculos = FakeVeiculos(viaWorker = { ResultadoWorker(emptyList(), emptyList()) })
        val favoritos = FakeFavoritos(listOf(LinhaSelecionada.Detro("415T", "Rota A")))
        val m = vm(veiculos, FakeCatalogo(cat), favoritos)
        advanceUntilIdle()

        m.atualizarAgora()
        advanceUntilIdle()

        assertEquals(setOf(1319, 1536), veiculos.detroRecebidas.map { it.idEmpresa }.toSet())
        assertEquals(setOf(1L, 2L), veiculos.detroRecebidas.map { it.idInterno }.toSet())
    }

    @Test
    fun `unresolved DETRO waits for catalog before real refresh and success timestamp`() =
        runTest(main.dispatcher) {
            val catalogoIniciado = CompletableDeferred<Unit>()
            val catalogoResposta = CompletableDeferred<List<LinhaDetro>>()
            val catalogo = FakeCatalogo(
                obterSuspend = {
                    catalogoIniciado.complete(Unit)
                    catalogoResposta.await()
                }
            )
            val veiculos = FakeVeiculos(
                viaWorker = { ResultadoWorker(emptyList(), emptyList()) }
            ).apply { simularRepositorioRealEmLoteVazio = true }
            val favoritos = FakeFavoritos(listOf(LinhaSelecionada.Detro("415T", "Rota A")))
            val m = vm(veiculos, catalogo, favoritos)
            runCurrent()
            assertTrue(catalogoIniciado.isCompleted)

            assertFalse(m.atualizarAgora())
            runCurrent()
            assertEquals(0, veiculos.workerChamadas)
            assertEquals(null, m.state.value.ultimaAtualizacaoMs)

            catalogoResposta.complete(
                listOf(
                    LinhaDetro(1, 1319, "415T", "415T ROTA A", ""),
                    LinhaDetro(2, 1536, "415T", "415T ROTA A", "")
                )
            )
            advanceUntilIdle()

            assertEquals(1, veiculos.workerChamadas)
            assertEquals(setOf(1319, 1536), veiculos.detroRecebidas.map { it.idEmpresa }.toSet())
            assertEquals(setOf(1L, 2L), veiculos.detroRecebidas.map { it.idInterno }.toSet())
            assertEquals(relogio, m.state.value.ultimaAtualizacaoMs)
        }

    // ---- atribuicao de falha por fonte (sem depender do texto do erro) ----

    @Test
    fun `resposta vazia sem falhas e vazio valido, nao erro`() = runTest {
        // Fora do horario de operacao: o Worker responde 200 sem veiculos.
        // Isso NAO pode ligar o aviso de falha nem impedir o carimbo de hora.
        val v = FakeVeiculos(viaWorker = { ResultadoWorker(emptyList(), emptyList()) })
        val m = vm(veiculos = v, favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"))))
        advanceUntilIdle()

        m.atualizarAgora(); advanceUntilIdle()

        assertEquals(EstadoFonte.EMPTY, m.state.value.statusFontes.getValue(Fonte.SPPO).estado)
        assertEquals(null, m.state.value.erro)
        assertEquals(relogio, m.state.value.ultimaAtualizacaoMs)
    }

    @Test
    fun `statusFontes manda mesmo quando o texto da falha cita outra fonte`() = runTest {
        // Regressao: o app deduzia a fonte procurando "SPPO"/"BRT"/"DETRO" no
        // texto do erro. Aqui a mensagem cita BRT, mas o campo estruturado diz
        // que quem falhou foi a SPPO — e o estruturado tem de vencer.
        val v = FakeVeiculos(viaWorker = {
            ResultadoWorker(
                veiculos = listOf(brtVeiculo("B1")),
                falhas = listOf("BRT: nada a declarar"),
                statusFontes = mapOf(
                    Fonte.SPPO to StatusFonte(EstadoFonte.ERROR),
                    Fonte.BRT to StatusFonte(EstadoFonte.FRESH, relogio, 1)
                )
            )
        })
        val m = vm(
            veiculos = v,
            favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"), LinhaSelecionada.Brt("10")))
        )
        advanceUntilIdle()

        m.atualizarAgora(); advanceUntilIdle()

        // A SPPO em erro dispara o recuo para a fonte direta — e esse recuo e o
        // sinal observavel de que o erro foi atribuido a ELA, nao ao BRT.
        // Com a deducao antiga pelo texto, o BRT e que teria sido marcado.
        assertEquals(1, v.sppoChamadas)
        assertEquals(EstadoFonte.FRESH, m.state.value.statusFontes.getValue(Fonte.BRT).estado)
    }

    @Test
    fun `falha sem statusFontes marca todas as fontes, sem adivinhar qual caiu`() = runTest {
        // Sem o campo estruturado nao da para saber de quem e a falha. Ser
        // pessimista com todas e preferivel a atribuir a fonte errada.
        val v = FakeVeiculos(viaWorker = {
            ResultadoWorker(listOf(brtVeiculo("B1")), listOf("erro generico do worker"))
        })
        val m = vm(
            veiculos = v,
            favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100"), LinhaSelecionada.Brt("10")))
        )
        advanceUntilIdle()

        m.atualizarAgora(); advanceUntilIdle()

        // O BRT nao tem recuo direto no caminho do Worker, entao o erro dele
        // fica visivel no estado. A SPPO tambem foi marcada em erro — o que se
        // observa pelo recuo direto ter sido acionado.
        assertEquals(EstadoFonte.ERROR, m.state.value.statusFontes.getValue(Fonte.BRT).estado)
        assertEquals(1, v.sppoChamadas)
        // O veiculo que chegou continua no mapa: pessimista no status, nunca
        // apagando posicao ja conhecida.
        assertTrue(m.state.value.veiculos.values.any { it.prefixo == "B1" })
    }

    @Test
    fun `catalog refresh waits for an active round and runs DETRO once`() = runTest(main.dispatcher) {
        val catalogoResposta = CompletableDeferred<List<LinhaDetro>>()
        val primeiraResposta = CompletableDeferred<ResultadoWorker>()
        val catalogo = FakeCatalogo(obterSuspend = { catalogoResposta.await() })
        val veiculos = FakeVeiculos(viaWorkerSuspend = { primeiraResposta.await() })
        val favoritos = FakeFavoritos(
            listOf(LinhaSelecionada.Sppo("100"), LinhaSelecionada.Detro("415T", "Rota A"))
        )
        val m = vm(veiculos, catalogo, favoritos)
        runCurrent()

        assertTrue(m.atualizarAgora())
        runCurrent()
        assertEquals(1, veiculos.workerChamadas)
        assertTrue(veiculos.detroRecebidas.isEmpty())

        catalogoResposta.complete(
            listOf(
                LinhaDetro(1, 1319, "415T", "415T ROTA A", ""),
                LinhaDetro(2, 1536, "415T", "415T ROTA A", "")
            )
        )
        runCurrent()
        assertEquals(1, veiculos.workerChamadas)

        primeiraResposta.complete(ResultadoWorker(emptyList(), emptyList()))
        advanceUntilIdle()

        assertEquals(2, veiculos.workerChamadas)
        assertEquals(setOf(1319, 1536), veiculos.detroRecebidas.map { it.idEmpresa }.toSet())
    }

    @Test
    fun `favoritos migram removendo clone municipal de codigo DETRO`() = runTest {
        val fav = FakeFavoritos(
            listOf(LinhaSelecionada.Detro("417T", "Xerém"), LinhaSelecionada.Sppo("417T"))
        )
        val m = vm(favoritos = fav)
        advanceUntilIdle()
        // o Sppo("417T") clone é removido; sobra só o DETRO
        assertEquals(1, m.state.value.selecionadas.size)
        assertTrue(m.state.value.selecionadas.first() is LinhaSelecionada.Detro)
    }

    @Test
    fun `ciclo exclusivo DETRO nao consulta SPPO quando so ha linha municipal`() = runTest {
        val veiculos = FakeVeiculos(viaWorker = { ResultadoWorker(emptyList(), emptyList()) })
        val m = vm(
            veiculos = veiculos,
            favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100")))
        )
        advanceUntilIdle()

        m.atualizarAgora(incluirDetro = true, incluirPrefeitura = false)
        advanceUntilIdle()

        assertEquals(0, veiculos.workerChamadas)
    }

    @Test
    fun `ciclo municipal envia somente codigos SPPO ao worker`() = runTest {
        val cat = listOf(LinhaDetro(1, 1536, "415T", "415T ROTA A", ""))
        val veiculos = FakeVeiculos(viaWorker = { ResultadoWorker(emptyList(), emptyList()) })
        val favoritos = FakeFavoritos(
            listOf(LinhaSelecionada.Sppo("100"), LinhaSelecionada.Detro("415T", "ROTA A"))
        )
        val m = vm(veiculos, FakeCatalogo(cat), favoritos)
        advanceUntilIdle()

        m.atualizarAgora(incluirDetro = false, incluirPrefeitura = true)
        advanceUntilIdle()

        assertEquals(setOf("100"), veiculos.sppoRecebidas)
        assertTrue(veiculos.detroRecebidas.isEmpty())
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

    // ---- Fase 5: checagem condicional do GTFS via Worker ----

    // sincronizarEmWifi() só roda com o polling ativo (iniciarPolling), e o
    // laço de polling nunca termina sozinho — advanceUntilIdle() aqui
    // travaria para sempre tentando esvaziar uma fila infinita. runCurrent()
    // basta: drena a checagem do GTFS (sem delay real) e para no primeiro
    // `withTimeoutOrNull` do polling, que só resolve mais adiante no tempo
    // virtual.
    @Test
    fun `sincronizacao em Wifi so baixa GTFS quando deveVerificar diz que nao e hora`() = runTest {
        val gtfs = FakeGtfs(deveVerificarValor = false)
        val m = vm(gtfs = gtfs)
        advanceUntilIdle()

        m.iniciarPolling()
        runCurrent()

        assertEquals(1, gtfs.deveVerificarChamadas)
        assertEquals(0, gtfs.verificarChamadas)
        // Encerra o laço infinito de polling ANTES do fim do teste: runTest
        // compartilha o TestCoroutineScheduler com Dispatchers.Main mockado, e
        // um pollingJob vivo o mantém tentando esvaziar uma fila que nunca
        // some — trava o teste sem timeout nenhum, não só um advanceUntilIdle
        // explícito.
        m.pararPolling()
    }

    @Test
    fun `sincronizacao em Wifi baixa GTFS quando deveVerificar diz que e hora`() = runTest {
        val gtfs = FakeGtfs(deveVerificarValor = true)
        val m = vm(gtfs = gtfs)
        advanceUntilIdle()

        m.iniciarPolling()
        runCurrent()

        assertEquals(1, gtfs.verificarChamadas)
        assertEquals(MensagemUi.CatalogoAtualizado(0), m.state.value.avisoGtfs)
        m.pararPolling()
    }

    @Test
    fun `baixar GTFS manualmente com resposta 304 avisa que ja esta atualizado`() = runTest {
        val gtfs = FakeGtfs(
            resultadoVerificacao = ResultadoVerificacaoGtfs(mapOf("100" to "Linha 100"), modificado = false)
        )
        val m = vm(gtfs = gtfs)
        advanceUntilIdle()

        m.baixarGtfs()
        advanceUntilIdle()

        assertEquals(1, gtfs.verificarChamadas)
        assertEquals(MensagemUi.CatalogoJaAtualizado, m.state.value.avisoGtfs)
        assertFalse(m.state.value.baixandoGtfs)
    }

    @Test
    fun `baixar GTFS manualmente com conteudo novo avisa quantidade de linhas`() = runTest {
        val gtfs = FakeGtfs(
            resultadoVerificacao = ResultadoVerificacaoGtfs(
                mapOf("100" to "Linha 100", "200" to "Linha 200"),
                modificado = true
            )
        )
        val m = vm(gtfs = gtfs)
        advanceUntilIdle()

        m.baixarGtfs()
        advanceUntilIdle()

        assertEquals(MensagemUi.CatalogoAtualizado(2), m.state.value.avisoGtfs)
        assertEquals(mapOf("100" to "Linha 100", "200" to "Linha 200"), m.state.value.rotasGtfs)
    }

    @Test
    fun `falha na checagem GTFS preserva estado e avisa falha`() = runTest {
        val gtfs = FakeGtfs(erroVerificacao = IllegalStateException("HTTP 503"))
        val m = vm(gtfs = gtfs)
        advanceUntilIdle()

        m.baixarGtfs()
        advanceUntilIdle()

        assertFalse(m.state.value.baixandoGtfs)
        assertEquals(MensagemUi.FalhaCatalogo("HTTP 503"), m.state.value.avisoGtfs)
    }

    @Test
    fun `baixar GTFS modificado recarrega tracados por sentido e paradas das selecionadas`() = runTest {
        val ponto = ParadaLinhaGtfs("P1", "Central", -22.9, -43.2, 1, 0, "Centro", null)
        val pontos = listOf(-22.9 to -43.2, -22.91 to -43.21)
        val gtfs = FakeGtfs(
            idadeDiasValor = null,
            resultadoVerificacao = ResultadoVerificacaoGtfs(mapOf("100" to "Linha 100"), modificado = true)
        )
        gtfs.aoVerificar = {
            gtfs.idadeDiasValor = 0L
            gtfs.paradas = listOf(ponto)
            gtfs.tracado = pontos
            gtfs.tracadosSentido = mapOf(0 to pontos, 1 to pontos.reversed())
        }
        val m = vm(
            gtfs = gtfs,
            favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100")))
        )
        advanceUntilIdle()

        m.carregarParadasDasSelecionadas()
        advanceUntilIdle()
        assertTrue(m.state.value.paradasChegada.isEmpty())

        m.baixarGtfs()
        advanceUntilIdle()

        assertEquals(listOf(ponto), m.state.value.paradasChegada[br.com.riobusrj.ui.chaveParadas(Fonte.SPPO, "100")])
        assertEquals(pontos, m.state.value.tracados["S:100"])
        assertEquals(2, m.state.value.tracadosSentido["S:100"]?.size)
    }

    @Test
    fun `selecionar duas linhas durante atualizacao em curso acumula uma unica consulta seguinte`() = runTest {
        val liberarPrimeira = CompletableDeferred<Unit>()
        val veiculos = FakeVeiculos()
        veiculos.viaWorkerSuspend = {
            if (veiculos.workerChamadas == 1) liberarPrimeira.await()
            ResultadoWorker(emptyList(), emptyList())
        }
        val m = vm(
            veiculos = veiculos,
            favoritos = FakeFavoritos(listOf(LinhaSelecionada.Sppo("100")))
        )
        advanceUntilIdle()

        m.atualizarAgora()
        runCurrent()
        assertEquals(1, veiculos.workerChamadas)

        m.alternarLinha(LinhaSelecionada.Sppo("200"))
        m.alternarLinha(LinhaSelecionada.Sppo("300"))
        runCurrent()
        assertEquals(1, veiculos.workerChamadas)

        liberarPrimeira.complete(Unit)
        advanceUntilIdle()

        assertEquals(2, veiculos.workerChamadas)
        assertEquals(setOf("100", "200", "300"), veiculos.sppoRecebidas)
    }

    @Test
    fun `com mais de tres linhas selecionadas carrega tracados extras para projecao sem desenhar no mapa`() = runTest {
        val pontos = listOf(-22.9 to -43.2, -22.91 to -43.21)
        val gtfs = FakeGtfs(tracado = pontos)
        val linhas = (1..4).map { LinhaSelecionada.Sppo("${it}00") }
        val m = vm(gtfs = gtfs, favoritos = FakeFavoritos(linhas))
        advanceUntilIdle()

        assertTrue("mapa continua limpo acima de 3 linhas", m.state.value.tracados.isEmpty())
        assertEquals(4, m.state.value.tracadosProjecao.size)
    }

    @Test
    fun `em rede medida sincroniza catalogo DETRO vencido mas segura o GTFS`() = runTest {
        var catalogoBuscado = 0
        val catalogo = object : CatalogoRepo {
            override suspend fun obterCatalogo(forcarRede: Boolean): List<LinhaDetro> {
                if (forcarRede) catalogoBuscado++
                return emptyList()
            }
            override suspend fun cacheVencido() = true
        }
        val gtfs = FakeGtfs(deveVerificarValor = true)
        val m = vm(catalogo = catalogo, gtfs = gtfs, rede = FakeRede(medida = true))
        advanceUntilIdle()

        m.iniciarPolling()
        runCurrent()

        assertEquals(1, catalogoBuscado)
        assertEquals(0, gtfs.verificarChamadas)
        m.pararPolling()
    }
}
