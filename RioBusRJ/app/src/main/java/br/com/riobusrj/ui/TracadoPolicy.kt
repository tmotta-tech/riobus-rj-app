package br.com.riobusrj.ui

import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.LinhaDetro
import br.com.riobusrj.data.model.SegmentoTracado
import br.com.riobusrj.data.model.TracadoLinha

private const val MAX_TRACADOS_AUTOMATICOS = 3

internal fun LinhaSelecionada.codigoDoTracado(): String? = when (this) {
    is LinhaSelecionada.Sppo -> codigo
    is LinhaSelecionada.Brt -> codigo
    is LinhaSelecionada.Detro -> null
}

internal fun linhasComTracado(selecionadas: List<LinhaSelecionada>): List<LinhaSelecionada> =
    selecionadas.filter { it.codigoDoTracado() != null }

/**
 * Até [MAX_TRACADOS_AUTOMATICOS] linhas, todos os traçados aparecem; acima disso só o
 * da linha filtrada, para o mapa não virar um novelo. [todasAsLinhas] é o modo extra
 * das Opções que desenha todos mesmo assim.
 */
internal fun linhasParaDesenhar(
    selecionadas: List<LinhaSelecionada>,
    filtroLinhaId: String?,
    habilitado: Boolean,
    todasAsLinhas: Boolean = false
): List<LinhaSelecionada> {
    if (!habilitado) return emptyList()
    val candidatas = linhasComTracado(selecionadas)
    return if (todasAsLinhas || selecionadas.size <= MAX_TRACADOS_AUTOMATICOS) {
        candidatas
    } else {
        candidatas.filter { it.chaveId == filtroLinhaId }
    }
}

internal fun linhasDetroParaDesenhar(
    selecionadas: List<LinhaSelecionada>,
    filtroLinhaId: String?,
    habilitado: Boolean,
    todasAsLinhas: Boolean = false
): List<LinhaSelecionada.Detro> {
    if (!habilitado) return emptyList()
    val candidatas = selecionadas.filterIsInstance<LinhaSelecionada.Detro>()
    return if (todasAsLinhas || selecionadas.size <= MAX_TRACADOS_AUTOMATICOS) {
        candidatas
    } else {
        candidatas.filter { it.chaveId == filtroLinhaId }
    }
}

internal fun reterTracadosSolicitados(
    atuais: Map<String, List<Pair<Double, Double>>>,
    solicitadas: List<LinhaSelecionada>
): Map<String, List<Pair<Double, Double>>> {
    val ids = solicitadas.map(LinhaSelecionada::chaveId).toSet()
    return atuais.filterKeys { it in ids }
}

internal fun reterTracadosDetroSolicitados(
    atuais: Map<String, List<SegmentoTracado>>,
    solicitadas: List<LinhaSelecionada>
): Map<String, List<SegmentoTracado>> {
    val ids = solicitadas.map(LinhaSelecionada::chaveId).toSet()
    return atuais.filterKeys { it in ids }
}

internal fun agruparTracadosDetro(
    tracados: List<TracadoLinha>,
    selecionadas: List<LinhaSelecionada.Detro>,
    catalogo: List<LinhaDetro>
): Map<String, List<SegmentoTracado>> = selecionadas.associate { selecionada ->
    val origens = LinhaSelecaoPolicy.resolverDetro(listOf(selecionada), catalogo)
        .map { it.idEmpresa to it.idInterno }
        .toSet()
    val segmentos = tracados
        .filter { (it.idEmpresa to it.idInterno) in origens }
        .flatMap(TracadoLinha::segmentos)
        .distinctBy { segmento ->
            Triple(
                segmento.origem.idEmpresa,
                segmento.origem.idInterno,
                segmento.sentido to segmento.pontos
            )
        }
    selecionada.chaveId to segmentos
}
