package br.com.riobusrj.ui

import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.StatusFonte
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.repository.VeiculosRepo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Consulta as duas fontes em paralelo e devolve o resultado de cada uma
 * separadamente: uma fonte fora do ar não pode derrubar a outra nem apagar as
 * posições que já estavam no mapa.
 */
internal class MainViewModelFleetCollector(
    private val veiculosRepo: VeiculosRepo,
    private val agoraMs: () -> Long
) {
    suspend fun coletar(
        selecao: List<LinhaSelecionada>,
        janelaSppoSegundos: Long
    ): List<Colheita> = coroutineScope {
        val tarefas = mutableListOf<Deferred<Colheita>>()

        val codigosSppo = selecao.filterIsInstance<LinhaSelecionada.Sppo>().map { it.codigo }.toSet()
        if (codigosSppo.isNotEmpty()) {
            tarefas += async {
                colher(Fonte.SPPO, selecao.filterIsInstance<LinhaSelecionada.Sppo>()) {
                    veiculosRepo.buscarSppo(codigosSppo, janelaSppoSegundos)
                }
            }
        }

        val brts = selecao.filterIsInstance<LinhaSelecionada.Brt>()
        if (brts.isNotEmpty()) {
            tarefas += async {
                colher(Fonte.BRT, brts) {
                    // Um request traz a frota inteira; o recorte é local.
                    val todos = veiculosRepo.buscarBrt(null)
                    val codigos = brts.mapNotNull { it.codigo?.uppercase() }.toSet()
                    val manterTodos = brts.any { it.codigo == null }
                    todos.filter { manterTodos || it.linhaCodigo.uppercase() in codigos }
                }
            }
        }

        tarefas.awaitAll()
    }

    /**
     * Lista vazia sem exceção é vazio VÁLIDO (fora do horário de operação, frota
     * sem GPS) — estado diferente de erro, e que não pode ligar aviso de falha.
     */
    private inline fun colher(
        fonte: Fonte,
        sucessos: List<LinhaSelecionada>,
        bloco: () -> List<Veiculo>
    ): Colheita = try {
        val veiculos = bloco()
        Colheita(
            veiculos,
            false,
            sucessos,
            mapOf(
                fonte to StatusFonte(
                    if (veiculos.isEmpty()) EstadoFonte.EMPTY else EstadoFonte.FRESH,
                    agoraMs(),
                    veiculos.size
                )
            )
        )
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        Colheita(emptyList(), true, statusFontes = mapOf(fonte to StatusFonte(EstadoFonte.ERROR)))
    }
}
