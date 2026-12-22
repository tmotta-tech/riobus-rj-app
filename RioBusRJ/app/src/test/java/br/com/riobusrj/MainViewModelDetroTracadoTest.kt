package br.com.riobusrj

import br.com.riobusrj.data.model.AppConfigRemota
import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.data.model.FaixaHorarioGtfs
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaDetro
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import br.com.riobusrj.data.model.ResultadoWorker
import br.com.riobusrj.data.model.SegmentoTracado
import br.com.riobusrj.data.model.OrigemTracado
import br.com.riobusrj.data.model.PontoGeografico
import br.com.riobusrj.data.model.TracadoFonte
import br.com.riobusrj.data.model.TracadoLinha
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.repository.CatalogoRepo
import br.com.riobusrj.data.repository.EmptyTracadoRepo
import br.com.riobusrj.data.repository.FavoritosRepo
import br.com.riobusrj.data.repository.GtfsRepo
import br.com.riobusrj.data.repository.TracadoRepo
import br.com.riobusrj.data.repository.VeiculosRepo
import br.com.riobusrj.ui.MainViewModel
import br.com.riobusrj.util.EstadoRede
import br.com.riobusrj.util.RedeMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModelDetroTracadoTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `resultado de carregamento cancelado nao vence selecao nova`() = runTest(main.dispatcher) {
        val a = LinhaDetro(10L, 1319, "415T", "415T CAXIAS - BARRA", "")
        val b = LinhaDetro(11L, 1536, "417T", "417T NITEROI - BARRA", "")
        val selecionadaA = LinhaSelecionada.Detro("415T", "CAXIAS - BARRA")
        val bloqueado = BlockingTracadoRepo(a, b)
        val vm = MainViewModel(
            EmptyVeiculos(),
            Cat(listOf(a, b)),
            EmptyGtfs(),
            Fav(listOf(selecionadaA)),
            Rede(),
            agoraMs = { 1L },
            workerHabilitado = true,
            calculo = Dispatchers.Main,
            tracadoRepo = bloqueado
        )

        runCurrent()
        bloqueado.primeiroIniciado.await()
        vm.alternarLinha(LinhaSelecionada.Detro("417T", "NITEROI - BARRA"))
        advanceUntilIdle()

        assertTrue(vm.state.value.tracadosDetro[selecionadaA.chaveId].orEmpty().isEmpty())
        assertTrue(vm.state.value.tracadosDetro.values.flatten().any { it.origem.idInterno == b.idInterno })
    }

    private class BlockingTracadoRepo(
        private val a: LinhaDetro,
        private val b: LinhaDetro
    ) : TracadoRepo {
        val primeiroIniciado = CompletableDeferred<Unit>()
        private var chamadas = 0
        override suspend fun tracados(linhas: List<LinhaDetro>): List<TracadoLinha> {
            chamadas++
            if (chamadas == 1) {
                primeiroIniciado.complete(Unit)
                try {
                    kotlinx.coroutines.awaitCancellation()
                } catch (_: CancellationException) {
                    return listOf(geometria(a))
                }
            }
            return listOf(geometria(b))
        }
    }

    private companion object {
        fun geometria(linha: LinhaDetro) = TracadoLinha(
            linha.idEmpresa, linha.idInterno, linha.codigoComercial,
            listOf(SegmentoTracado(
                OrigemTracado(TracadoFonte.DETRO, linha.idEmpresa, linha.idInterno), "ida",
                listOf(PontoGeografico(-22.9, -43.2), PontoGeografico(-22.91, -43.21))
            ))
        )
    }

    private class EmptyVeiculos : VeiculosRepo {
        override suspend fun buscarViaWorker(sppoCodigos: Set<String>, brtTodos: Boolean, brtCodigos: Set<String>, detroLinhas: List<LinhaDetro>) = ResultadoWorker(emptyList(), emptyList())
        override suspend fun buscarDetro(linha: LinhaDetro) = emptyList<Veiculo>()
        override suspend fun buscarSppo(linhas: Set<String>, janelaSegundos: Long) = emptyList<Veiculo>()
        override suspend fun buscarBrt(linhaFiltro: String?) = emptyList<Veiculo>()
        override suspend fun buscarConfigApp(): AppConfigRemota? = null
    }

    private class Cat(private val linhas: List<LinhaDetro>) : CatalogoRepo {
        override suspend fun obterCatalogo(forcarRede: Boolean) = linhas
        override suspend fun cacheVencido() = false
    }

    private class EmptyGtfs : GtfsRepo {
        override suspend fun indiceLocal() = emptyMap<String, String>()
        override suspend fun idadeDias() = 0L
        override suspend fun baixarAtualizar() = emptyMap<String, String>()
        override suspend fun tracadoDaRota(codigo: String) = emptyList<Pair<Double, Double>>()
        override suspend fun paradasDaRota(codigo: String) = emptyList<ParadaLinhaGtfs>()
        override suspend fun frequenciasDaRota(codigo: String) = emptyList<FaixaHorarioGtfs>()
    }

    private class Fav(inicial: List<LinhaSelecionada>) : FavoritosRepo {
        override val favoritos: Flow<List<LinhaSelecionada>> = flowOf(inicial)
        override val tema = flowOf("auto")
        override val ocultarInativos = flowOf(false)
        override suspend fun salvar(linhas: List<LinhaSelecionada>) = Unit
        override suspend fun salvarTema(tema: String) = Unit
        override suspend fun salvarOcultarInativos(valor: Boolean) = Unit
        override val mostrarNomes = flowOf(false)
        override val alertas: Flow<List<AlertaParada>> = flowOf(emptyList())
        override val tracadosAtivos = flowOf(true)
    }

    private class Rede : RedeMonitor {
        override val estado = MutableStateFlow(EstadoRede(conectado = true, medida = false))
    }
}
