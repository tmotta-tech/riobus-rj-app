package br.com.riobusrj.ui

import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaDetro
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.ResultadoWorker
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.repository.ResultadoSppoDireto
import br.com.riobusrj.data.repository.VeiculosRepo
import br.com.riobusrj.data.network.HttpStatusException
import br.com.riobusrj.data.network.RetryBackoffPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainViewModelFleetCollectorTest {

    @Test
    fun `falha transitoria tenta o Worker novamente apos quinze segundos`() = runTest {
        var agora = 1_000L
        val repo = FakeVeiculosRepo(falhasWorkerAntesDoSucesso = 1)
        val collector = MainViewModelFleetCollector(
            repo, { agora }, workerHabilitado = true, retryPolicy = semJitter()
        )
        val selecao = listOf(LinhaSelecionada.Sppo("100"))

        collector.coletar(selecao, emptyList(), false, true, 60)
        assertEquals(1, repo.chamadasWorker)

        agora += 14_999
        collector.coletar(selecao, emptyList(), false, true, 60)
        assertEquals(1, repo.chamadasWorker)

        agora += 1
        collector.coletar(selecao, emptyList(), false, true, 60)
        assertEquals(2, repo.chamadasWorker)
    }

    @Test
    fun `falhas consecutivas aumentam o recuo e sucesso restaura o recuo inicial`() = runTest {
        var agora = 1_000L
        val repo = FakeVeiculosRepo(falhasWorkerAntesDoSucesso = 2)
        val collector = MainViewModelFleetCollector(
            repo, { agora }, workerHabilitado = true, retryPolicy = semJitter()
        )
        val selecao = listOf(LinhaSelecionada.Sppo("100"))

        collector.coletar(selecao, emptyList(), false, true, 60)
        agora += 15_000
        collector.coletar(selecao, emptyList(), false, true, 60)

        agora += 29_999
        collector.coletar(selecao, emptyList(), false, true, 60)
        assertEquals(2, repo.chamadasWorker)

        agora += 1
        collector.coletar(selecao, emptyList(), false, true, 60)
        assertEquals(3, repo.chamadasWorker)

        repo.falharSempre = true
        collector.coletar(selecao, emptyList(), false, true, 60)
        assertEquals(4, repo.chamadasWorker)

        agora += 15_000
        collector.coletar(selecao, emptyList(), false, true, 60)
        assertEquals(5, repo.chamadasWorker)
    }

    @Test
    fun `Retry-After do Worker prevalece sobre recuo local`() = runTest {
        var agora = 1_000L
        val repo = FakeVeiculosRepo(
            falhasWorkerAntesDoSucesso = 0,
            erroWorker = HttpStatusException(429, "60", nowMillis = agora)
        ).apply { falharSempre = true }
        val collector = MainViewModelFleetCollector(
            repo, { agora }, workerHabilitado = true, retryPolicy = semJitter()
        )
        val selecao = listOf(LinhaSelecionada.Sppo("100"))

        collector.coletar(selecao, emptyList(), false, true, 60)
        agora += 59_999
        collector.coletar(selecao, emptyList(), false, true, 60)
        assertEquals(1, repo.chamadasWorker)

        agora += 1
        collector.coletar(selecao, emptyList(), false, true, 60)
        assertEquals(2, repo.chamadasWorker)
    }

    @Test(expected = CancellationException::class)
    fun `cancelamento do Worker propaga sem virar fallback`() = runTest {
        val repo = FakeVeiculosRepo(
            falhasWorkerAntesDoSucesso = 0,
            erroWorker = CancellationException("cancelado")
        ).apply { falharSempre = true }
        val collector = MainViewModelFleetCollector(
            repo, { 1_000L }, workerHabilitado = true, retryPolicy = semJitter()
        )

        collector.coletar(
            listOf(LinhaSelecionada.Sppo("100")),
            emptyList(),
            incluirDetro = false,
            incluirPrefeitura = true,
            janelaSppoSegundos = 60
        )
    }

    @Test
    fun `espera de 30 s da ITS nao gera erro artificial entre buscas`() = runTest {
        var agora = 10_000L
        val repo = FakeVeiculosRepo(falhasWorkerAntesDoSucesso = 0).apply { falharSempre = true }
        val collector = MainViewModelFleetCollector(
            repo, { agora }, workerHabilitado = false, retryPolicy = semJitter()
        )
        val selecao = listOf(LinhaSelecionada.Sppo("457"))

        val t0 = collector.coletar(selecao, emptyList(), false, true, 60).single()
        assertEquals(1, repo.chamadasSppo)
        assertFalse(t0.falhou)

        agora += 15_000
        val t15 = collector.coletar(selecao, emptyList(), false, true, 60).single()
        assertEquals(1, repo.chamadasSppo)
        assertFalse("espera não deve virar erro", t15.falhou)
        assertTrue("espera não deve sobrescrever status", t15.statusFontes.isEmpty())

        agora += 15_000
        val t30 = collector.coletar(selecao, emptyList(), false, true, 60).single()
        assertEquals(2, repo.chamadasSppo)
        assertFalse(t30.falhou)
    }

    @Test
    fun `brt direto filtra por linha especifica e baixa frota inteira apenas para todos`() = runTest {
        val repo = FakeVeiculosRepo(falhasWorkerAntesDoSucesso = 0).apply { falharSempre = true }
        val collector = MainViewModelFleetCollector(
            repo, { 1_000L }, workerHabilitado = false, retryPolicy = semJitter()
        )

        collector.coletar(listOf(LinhaSelecionada.Brt("10")), emptyList(), false, true, 60)
        assertEquals(listOf("10"), repo.filtrosBrt)

        repo.filtrosBrt.clear()
        collector.coletar(listOf(LinhaSelecionada.Brt(null)), emptyList(), false, true, 60)
        assertEquals(listOf<String?>(null), repo.filtrosBrt)
    }

    @Test
    fun `sppo direto com cobertura parcial marca STALE e so confirma linhas atendidas`() = runTest {
        val repo = FakeVeiculosRepo(
            falhasWorkerAntesDoSucesso = 0,
            sppoDetalhado = ResultadoSppoDireto(
                veiculos = emptyList(),
                linhasAtendidas = setOf("100"),
                coberturaParcial = true
            )
        ).apply { falharSempre = true }
        val collector = MainViewModelFleetCollector(
            repo, { 1_000L }, workerHabilitado = false, retryPolicy = semJitter()
        )
        val selecao = listOf(LinhaSelecionada.Sppo("100"), LinhaSelecionada.Sppo("200"))

        val colheita = collector.coletar(selecao, emptyList(), false, true, 60).single()
        assertEquals(EstadoFonte.STALE, colheita.statusFontes[Fonte.SPPO]?.estado)
        assertEquals(listOf(LinhaSelecionada.Sppo("100")), colheita.sucessos)
    }

    private fun semJitter() = RetryBackoffPolicy(
        initialDelayMillis = 15_000,
        maxDelayMillis = 5 * 60_000,
        jitterRatio = 0.0
    )

    private class FakeVeiculosRepo(
        private var falhasWorkerAntesDoSucesso: Int,
        private val erroWorker: Exception = IllegalStateException("falha transitória"),
        private val sppoDetalhado: ResultadoSppoDireto? = null
    ) : VeiculosRepo {
        var chamadasWorker = 0
        var chamadasSppo = 0
        val filtrosBrt = mutableListOf<String?>()
        var falharSempre = false

        override suspend fun buscarViaWorker(
            sppoCodigos: Set<String>,
            brtTodos: Boolean,
            brtCodigos: Set<String>,
            detroLinhas: List<LinhaDetro>
        ): ResultadoWorker {
            chamadasWorker++
            if (falharSempre || falhasWorkerAntesDoSucesso-- > 0) {
                throw erroWorker
            }
            return ResultadoWorker(emptyList(), emptyList())
        }

        override suspend fun buscarDetro(linha: LinhaDetro): List<Veiculo> = emptyList()
        override suspend fun buscarSppo(linhas: Set<String>, janelaSegundos: Long): List<Veiculo> {
            chamadasSppo++
            return emptyList()
        }

        override suspend fun buscarSppoDetalhado(linhas: Set<String>, janelaSegundos: Long): ResultadoSppoDireto {
            if (sppoDetalhado != null) {
                chamadasSppo++
                return sppoDetalhado
            }
            return super.buscarSppoDetalhado(linhas, janelaSegundos)
        }

        override suspend fun buscarBrt(linhaFiltro: String?): List<Veiculo> {
            filtrosBrt += linhaFiltro
            return emptyList()
        }
    }
}
