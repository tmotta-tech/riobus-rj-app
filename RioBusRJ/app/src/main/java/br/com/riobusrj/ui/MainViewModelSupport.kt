package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.model.StatusFonte
import br.com.riobusrj.util.GeoUtils

/** Resultado de uma coleta, preservando sucesso parcial por seleção. */
internal data class Colheita(
    val veiculos: List<Veiculo>,
    val falhou: Boolean,
    val sucessos: List<LinhaSelecionada> = emptyList(),
    val statusFontes: Map<Fonte, StatusFonte> = emptyMap()
)

/** Regras de identidade e poda compartilhadas por seleção, atualização e UI. */
internal object LinhaSelecaoPolicy {
    fun podar(
        veiculos: Map<String, Veiculo>,
        selecao: List<LinhaSelecionada>
    ): Map<String, Veiculo> {
        val codigosSppo = selecao.filterIsInstance<LinhaSelecionada.Sppo>()
            .map { it.codigo.uppercase() }.toSet()
        val brts = selecao.filterIsInstance<LinhaSelecionada.Brt>()
        val brtCodigos = brts.mapNotNull { it.codigo?.uppercase() }.toSet()
        val brtTodos = brts.any { it.codigo == null }

        return veiculos.filterValues { v ->
            when (v.fonte) {
                Fonte.SPPO -> v.linhaCodigo.uppercase() in codigosSppo
                Fonte.BRT -> brtTodos || v.linhaCodigo.uppercase() in brtCodigos
            }
        }
    }
}

internal data class FrotaReduction(
    val state: UiState,
    val teveSucessoSppo: Boolean
)

/** Aplica uma rodada à frota sem conhecer o ciclo de polling ou a rede. */
internal class FrotaStateReducer(
    private val agoraMs: () -> Long
) {
    fun aplicar(
        state: UiState,
        resultados: List<Colheita>,
        selecaoDaRodadaAindaAtual: Boolean,
        agora: Long = agoraMs()
    ): FrotaReduction {
        val sucessosValidos = if (selecaoDaRodadaAindaAtual) {
            resultados.flatMap { it.sucessos }
        } else {
            val chavesAtuais = state.selecionadas.map { it.chaveId }.toSet()
            resultados.flatMap { it.sucessos }.filter { it.chaveId in chavesAtuais }
        }
        val anteriores = state.veiculos
        val novos = HashMap(state.veiculos)

        fun acumular(veiculo: Veiculo) {
            var atual = if (veiculo.linhaNome == null) {
                state.rotasGtfs[veiculo.linhaCodigo.uppercase()]
                    ?.let { veiculo.copy(linhaNome = it) } ?: veiculo
            } else veiculo

            val anterior = anteriores[atual.chave]
            if (anterior != null &&
                (atual.direcaoGraus == null || atual.paradoDesdeMs == null)
            ) {
                val moveu = GeoUtils.distanciaMetros(
                    anterior.latitude, anterior.longitude,
                    atual.latitude, atual.longitude
                ) >= 15.0
                // SPPO e BRT trazem direção nativa; se um ping vier sem ela,
                // preserva a última conhecida em vez de girar o marcador.
                if (atual.direcaoGraus == null) {
                    atual = atual.copy(direcaoGraus = anterior.direcaoGraus)
                }
                if (atual.paradoDesdeMs == null) {
                    atual = atual.copy(
                        paradoDesdeMs = if (moveu) agora
                        else anterior.paradoDesdeMs ?: anterior.recebidoEmMs
                    )
                }
            }
            novos[atual.chave] = atual
        }
        resultados.forEach { it.veiculos.forEach(::acumular) }

        novos.values.removeAll { agora - it.recebidoEmMs > 10 * 60_000 }
        val statusAtualizados = state.statusFontes.toMutableMap()
        val fontesAindaSelecionadas = state.selecionadas.map { linha ->
            when (linha) {
                is LinhaSelecionada.Sppo -> Fonte.SPPO
                is LinhaSelecionada.Brt -> Fonte.BRT
            }
        }.toSet()
        resultados.forEach { resultado ->
            resultado.statusFontes.forEach { (fonte, status) ->
                if (selecaoDaRodadaAindaAtual || fonte in fontesAindaSelecionadas) {
                    statusAtualizados[fonte] = status
                }
            }
        }
        val temErro = statusAtualizados.values.any { it.estado == EstadoFonte.ERROR } ||
            resultados.any { it.falhou && it.statusFontes.isEmpty() }
        val teveSucessoSppo = sucessosValidos.any { it is LinhaSelecionada.Sppo }
        return FrotaReduction(
            state = state.copy(
                veiculos = LinhaSelecaoPolicy.podar(novos, state.selecionadas),
                statusFontes = statusAtualizados,
                ultimaAtualizacaoMs = if (sucessosValidos.isNotEmpty()) agora
                else state.ultimaAtualizacaoMs,
                atualizando = false,
                erro = if (temErro) MensagemUi.FalhaEmUmaFonte else null
            ),
            teveSucessoSppo = teveSucessoSppo
        )
    }
}
