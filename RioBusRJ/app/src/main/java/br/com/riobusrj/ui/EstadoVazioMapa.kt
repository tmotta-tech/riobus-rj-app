package br.com.riobusrj.ui

import br.com.riobusrj.data.model.EstadoFonte
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada

internal enum class EstadoVazioMapa {
    SEM_VEICULOS,
    FALHA_CONSULTA
}

internal fun estadoVazioMapa(mapa: MapaState, cabecalho: CabecalhoState): EstadoVazioMapa {
    if (cabecalho.semConexao) return EstadoVazioMapa.FALHA_CONSULTA
    val fontesSelecionadas = mapa.selecionadas.mapTo(mutableSetOf()) { selecao ->
        when (selecao) {
            is LinhaSelecionada.Detro -> Fonte.DETRO
            is LinhaSelecionada.Sppo -> Fonte.SPPO
            is LinhaSelecionada.Brt -> Fonte.BRT
        }
    }
    return if (fontesSelecionadas.any { cabecalho.statusFontes[it]?.estado == EstadoFonte.ERROR }) {
        EstadoVazioMapa.FALHA_CONSULTA
    } else {
        EstadoVazioMapa.SEM_VEICULOS
    }
}
