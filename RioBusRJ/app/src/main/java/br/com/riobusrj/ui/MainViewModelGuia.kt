package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.repository.GtfsRepo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Linhas com paradas guardadas para a previsão; cada uma são centenas de pontos. */
private const val MAX_LINHAS_COM_PARADAS = 16

/** Guia da linha (paradas e frequências) e as paradas GTFS usadas na previsão. */
internal class MainViewModelGuia(
    private val state: MutableStateFlow<UiState>,
    private val escopo: CoroutineScope,
    private val gtfsRepo: GtfsRepo
) {
    private var guiaJob: Job? = null
    private val paradasEmCarga = mutableSetOf<String>()
    private var gtfsGeneration = 0L

    fun abrirGuiaLinha(linha: LinhaSelecionada) {
        val codigo = when (linha) {
            is LinhaSelecionada.Sppo -> linha.codigo
            is LinhaSelecionada.Brt -> linha.codigo
            is LinhaSelecionada.Detro -> null
        }
        guiaJob?.cancel()
        if (linha is LinhaSelecionada.Detro) {
            // Sem paradas no GTFS: o guia abre para marcar o lugar de embarque.
            state.update {
                it.copy(
                    linhaGuiaId = linha.chaveId,
                    linhaGuiaCodigo = linha.codigo,
                    linhaGuiaRotulo = linha.rotulo,
                    linhaGuiaDetro = true,
                    paradasGuia = emptyList(),
                    frequenciasGuia = emptyList(),
                    carregandoGuia = false
                )
            }
            return
        }
        if (codigo == null) {
            state.update {
                it.copy(avisoGtfs = MensagemUi.GuiaIndisponivel)
            }
            return
        }
        guiaJob = escopo.launch {
            state.update {
                it.copy(
                    linhaGuiaId = linha.chaveId,
                    linhaGuiaCodigo = codigo,
                    linhaGuiaRotulo = linha.rotulo,
                    linhaGuiaDetro = false,
                    paradasGuia = emptyList(),
                    frequenciasGuia = emptyList(),
                    carregandoGuia = true
                )
            }
            val paradas = async { gtfsRepo.paradasDaRota(codigo) }
            val frequencias = async { gtfsRepo.frequenciasDaRota(codigo) }
            val vencidaEm = async { gtfsRepo.programacaoVencidaEm() }
            val paradasCarregadas = paradas.await()
            val frequenciasCarregadas = frequencias.await()
            val programacaoVencidaEm = vencidaEm.await()
            state.update {
                it.copy(
                    paradasGuia = paradasCarregadas,
                    frequenciasGuia = frequenciasCarregadas,
                    programacaoVencidaEm = programacaoVencidaEm,
                    carregandoGuia = false
                )
            }
        }
    }

    fun fecharGuiaLinha() {
        guiaJob?.cancel()
        guiaJob = null
        state.update {
            it.copy(
                linhaGuiaId = null,
                linhaGuiaDetro = false,
                linhaGuiaCodigo = null,
                linhaGuiaRotulo = null,
                paradasGuia = emptyList(),
                frequenciasGuia = emptyList(),
                carregandoGuia = false
            )
        }
    }

    /** Paradas das linhas acompanhadas, para o cartão "Próximo no seu ponto". */
    fun carregarParadasDasSelecionadas() {
        state.value.selecionadas.forEach { linha ->
            when (linha) {
                is LinhaSelecionada.Sppo -> carregarParadas(Fonte.SPPO, linha.codigo)
                is LinhaSelecionada.Brt -> linha.codigo?.let { carregarParadas(Fonte.BRT, it) }
                is LinhaSelecionada.Detro -> Unit
            }
        }
    }

    /** Paradas das linhas com alerta ativo, recarregadas quando o GTFS muda. */
    fun carregarParadasDosAlertas() {
        state.value.alertasParada.forEach { alerta ->
            val fonte = AlertaChegadaPolicy.fonteDoAlerta(alerta) ?: return@forEach
            carregarParadas(fonte, alerta.linhaCodigo)
        }
    }

    /**
     * Paradas GTFS de uma linha, para a previsão até o ponto, o cartão do
     * próximo ônibus e o aviso de chegada. Carregadas sob demanda (o arquivo
     * de paradas é grande) e mantidas para as últimas linhas usadas; DETRO
     * não tem paradas no GTFS.
     */
    fun carregarParadas(fonte: Fonte, codigo: String) {
        if (fonte == Fonte.DETRO) return
        val chave = chaveParadas(fonte, codigo)
        if (chave in state.value.paradasChegada || !paradasEmCarga.add(chave)) return
        val geracao = gtfsGeneration
        escopo.launch {
            try {
                val paradas = gtfsRepo.paradasDaRota(codigo)
                if (geracao != gtfsGeneration) return@launch
                // Antes do primeiro download do GTFS não guardar lista vazia em cache.
                if (paradas.isEmpty() && state.value.gtfsIdadeDias == null) return@launch
                state.update { estado ->
                    val atualizadas = estado.paradasChegada - chave + (chave to paradas)
                    estado.copy(paradasChegada = atualizadas.entries.toList().takeLast(MAX_LINHAS_COM_PARADAS)
                        .associate { it.key to it.value })
                }
            } finally {
                if (geracao == gtfsGeneration) paradasEmCarga -= chave
            }
        }
    }

    /** O GTFS mudou: as paradas guardadas e as que estão a caminho não valem mais. */
    fun esquecerParadas() {
        gtfsGeneration++
        paradasEmCarga.clear()
        state.update { it.copy(paradasChegada = emptyMap()) }
    }

    fun cancelar() {
        guiaJob?.cancel()
    }
}
