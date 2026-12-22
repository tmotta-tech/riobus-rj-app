package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.LinhaDetro
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.RotaDetroId
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.model.StatusFonte
import br.com.riobusrj.data.source.DetroNormalizador
import br.com.riobusrj.util.GeoUtils

/** Resultado de uma coleta, preservando sucesso parcial por seleção. */
internal data class Colheita(
    val veiculos: List<Veiculo>,
    val falhou: Boolean,
    val sucessos: List<LinhaSelecionada> = emptyList(),
    val statusFontes: Map<Fonte, StatusFonte> = emptyMap()
)

internal fun LinhaSelecionada.corresponde(veiculo: Veiculo): Boolean = when (this) {
    is LinhaSelecionada.Sppo -> veiculo.fonte == Fonte.SPPO &&
        codigo.equals(veiculo.linhaCodigo, ignoreCase = true)
    is LinhaSelecionada.Brt -> veiculo.fonte == Fonte.BRT &&
        (codigo == null || codigo.equals(veiculo.linhaCodigo, ignoreCase = true))
    is LinhaSelecionada.Detro -> veiculo.fonte == Fonte.DETRO &&
        codigo.equals(veiculo.linhaCodigo, ignoreCase = true) &&
        (idsInternos.isEmpty() || veiculo.rotaId in idsInternos)
}

/** Regras de identidade e poda compartilhadas por seleção, atualização e UI. */
internal object LinhaSelecaoPolicy {
    fun enriquecerIdsDetro(
        selecao: List<LinhaSelecionada>,
        catalogo: List<LinhaDetro>
    ): List<LinhaSelecionada> = selecao.map { linha ->
        if (linha !is LinhaSelecionada.Detro) return@map linha
        val ids = resolverDetro(listOf(linha), catalogo).map(LinhaDetro::idInterno).toSet()
        if (ids.isEmpty() || ids == linha.idsInternos) linha else linha.copy(idsInternos = ids)
    }

    fun podar(
        veiculos: Map<String, Veiculo>,
        selecao: List<LinhaSelecionada>
    ): Map<String, Veiculo> {
        return veiculos.filterValues { v ->
            selecao.any { it.corresponde(v) }
        }
    }

    fun resolverDetro(
        selecao: List<LinhaSelecionada>,
        catalogo: List<LinhaDetro>
    ): List<LinhaDetro> {
        val rotas = selecao.filterIsInstance<LinhaSelecionada.Detro>()
            .map { it.codigo.uppercase() to it.rotaId.uppercase() }
            .toSet()
        if (rotas.isEmpty()) return emptyList()
        val indice = indiceDoCatalogo(catalogo)
        // Na ordem do catálogo, como o filtro linear que este índice substitui.
        return rotas.flatMap { indice[it].orEmpty() }.distinct().sorted().map(catalogo::get)
    }

    /**
     * Posições no catálogo por (código, rota). Normalizar a rota custa NFD e
     * regex por linha, e `resolverDetro` roda várias vezes a cada ciclo de
     * polling, na thread principal; o catálogo só muda quando é recarregado.
     */
    private class IndiceCatalogo(val catalogo: List<LinhaDetro>, val posicoes: Map<Pair<String, String>, List<Int>>)

    @Volatile private var indiceCatalogo: IndiceCatalogo? = null

    private fun indiceDoCatalogo(catalogo: List<LinhaDetro>): Map<Pair<String, String>, List<Int>> {
        indiceCatalogo?.takeIf { it.catalogo === catalogo }?.let { return it.posicoes }
        val posicoes = catalogo.indices.groupBy { i ->
            val linha = catalogo[i]
            linha.codigoComercial.uppercase() to
                RotaDetroId.normalizar(DetroNormalizador.nomeExibicao(linha)).uppercase()
        }
        indiceCatalogo = IndiceCatalogo(catalogo, posicoes)
        return posicoes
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
        val novos = HashMap(state.veiculos)

        fun acumular(veiculo: Veiculo) {
            // Carimbo no futuro vira o instante da observação ANTES de qualquer
            // comparação: um GPS adiantado congelaria o marcador.
            val normalizado = ObservacaoPolicy.normalizar(veiculo, agora)
            var atual = if (normalizado.fonte != Fonte.DETRO && normalizado.linhaNome == null) {
                state.rotasGtfs[normalizado.linhaCodigo.uppercase()]
                    ?.let { normalizado.copy(linhaNome = it) } ?: normalizado
            } else normalizado

            // O comparativo é o que JÁ foi acumulado nesta rodada, não o estado
            // do início dela: quando a SPPO do Worker falha, a rodada traz duas
            // colheitas do mesmo veículo e a ordem da lista não pode decidir
            // qual delas fica.
            val anterior = novos[atual.chave]

            // Posição só anda para frente no tempo. Ver ObservacaoPolicy.
            if (anterior != null && ObservacaoPolicy.regrediu(anterior, atual)) return

            // Aceitando: preserva o recebimento MAIS RECENTE dos dois. É o que
            // impede um snapshot velho de rejuvenescer um veículo cujo carimbo
            // de GPS não muda (BRT parado repete `datahora` por horas), agora
            // que `regrediu` não olha mais para este campo.
            if (anterior != null && anterior.recebidoEmMs > atual.recebidoEmMs) {
                atual = atual.copy(recebidoEmMs = anterior.recebidoEmMs)
            }

            if (anterior != null &&
                (atual.direcaoGraus == null || atual.paradoDesdeMs == null)
            ) {
                val moveu = GeoUtils.distanciaMetros(
                    anterior.latitude, anterior.longitude,
                    atual.latitude, atual.longitude
                ) >= 15.0
                if (atual.direcaoGraus == null) {
                    atual = atual.copy(
                        direcaoGraus = when (atual.fonte) {
                            Fonte.DETRO -> if (moveu) GeoUtils.rumoGraus(
                                anterior.latitude, anterior.longitude,
                                atual.latitude, atual.longitude
                            ) else anterior.direcaoGraus
                            Fonte.SPPO, Fonte.BRT -> anterior.direcaoGraus
                        }
                    )
                }
                if (atual.paradoDesdeMs == null) {
                    atual = atual.copy(
                        paradoDesdeMs = if (moveu) agora
                        else anterior.paradoDesdeMs ?: anterior.recebidoEmMs
                    )
                }
            }
            if (anterior != null && atual.fonte == Fonte.BRT) {
                atual = atual.copy(
                    direcaoGraus = GeoUtils.rumoBrtConferido(
                        atual.direcaoGraus, anterior.direcaoGraus,
                        anterior.latitude, anterior.longitude,
                        atual.latitude, atual.longitude
                    )
                )
            }
            novos[atual.chave] = atual
        }
        resultados.forEach { it.veiculos.forEach(::acumular) }

        novos.values.removeAll {
            idadeAtividadeMs(it, agora) > REMOVER_APOS_MS ||
                (it.sinalAtrasado && idadeObservacaoMs(it, agora) > IDADE_MAXIMA_SINAL_ATRASADO_MS)
        }
        val statusAtualizados = state.statusFontes.toMutableMap()
        val fontesAindaSelecionadas = state.selecionadas.map { linha ->
            when (linha) {
                is LinhaSelecionada.Sppo -> Fonte.SPPO
                is LinhaSelecionada.Brt -> Fonte.BRT
                is LinhaSelecionada.Detro -> Fonte.DETRO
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
