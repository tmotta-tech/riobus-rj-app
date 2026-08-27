package br.com.riobusrj.data.repository

import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.model.FaixaHorarioGtfs
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import br.com.riobusrj.data.model.AlertaParada
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * Interfaces dos colaboradores do MainViewModel. Existem para permitir fakes
 * nos testes (o data-layer isola a implementação real por trás delas).
 */

interface VeiculosRepo {
    suspend fun buscarSppo(linhas: Set<String>, janelaSegundos: Long = 60): List<Veiculo>
    suspend fun buscarBrt(linhaFiltro: String? = null): List<Veiculo>
}

interface GtfsRepo {
    suspend fun indiceLocal(): Map<String, String>
    suspend fun idadeDias(): Long?
    suspend fun baixarAtualizar(): Map<String, String>
    /** Traçado (lista de pontos) de uma rota pelo código; vazio se indisponível. */
    suspend fun tracadoDaRota(codigo: String): List<Pair<Double, Double>>
    suspend fun paradasDaRota(codigo: String): List<ParadaLinhaGtfs> = emptyList()
    suspend fun frequenciasDaRota(codigo: String): List<FaixaHorarioGtfs> = emptyList()
}

interface FavoritosRepo {
    val favoritos: Flow<List<LinhaSelecionada>>
    val tema: Flow<String>
    val ocultarInativos: Flow<Boolean>
    val intervaloAtualizacaoSegundos: Flow<Int>
        get() = flowOf(15)
    /** Etiqueta com o código da linha ao lado de cada ônibus no mapa. */
    val mostrarNomes: Flow<Boolean>
        get() = flowOf(false)
    val alertas: Flow<List<AlertaParada>>
        get() = flowOf(emptyList())
    suspend fun salvar(linhas: List<LinhaSelecionada>)
    suspend fun salvarTema(tema: String)
    suspend fun salvarOcultarInativos(valor: Boolean)
    suspend fun salvarIntervaloAtualizacao(segundos: Int) = Unit
    suspend fun salvarMostrarNomes(valor: Boolean) = Unit
    suspend fun salvarAlertas(alertas: List<AlertaParada>) = Unit
}
