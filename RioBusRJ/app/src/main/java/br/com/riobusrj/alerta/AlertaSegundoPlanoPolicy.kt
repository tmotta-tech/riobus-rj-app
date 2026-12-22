package br.com.riobusrj.alerta

import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.data.model.LinhaDetro
import br.com.riobusrj.ui.linhaDetroDoAlerta

/**
 * O que consultar para cobrir os alertas ligados. DETRO entra pelos lugares
 * marcados, com as linhas internas guardadas no próprio aviso.
 */
internal data class ConsultaAlertas(
    val sppo: Set<String>,
    val brtCodigos: Set<String>,
    val brtTodos: Boolean,
    val detro: List<LinhaDetro> = emptyList()
) {
    val vazia: Boolean get() = sppo.isEmpty() && brtCodigos.isEmpty() && !brtTodos && detro.isEmpty()
}

internal object AlertaSegundoPlanoPolicy {
    /** Tempo máximo acompanhando com o app fechado; depois disso o serviço se encerra sozinho. */
    const val DURACAO_MAXIMA_MS = 45 * 60_000L
    const val INTERVALO_MINIMO_SEGUNDOS = 15

    fun consulta(alertas: List<AlertaParada>): ConsultaAlertas {
        val sppo = LinkedHashSet<String>()
        val brt = LinkedHashSet<String>()
        var brtTodos = false
        val detro = LinkedHashMap<Pair<Int, Long>, LinhaDetro>()
        for (alerta in alertas) {
            if (alerta.linhaId.startsWith("D:")) {
                alerta.detroLinhas.mapNotNull(::linhaDetroDoAlerta)
                    .forEach { detro.putIfAbsent(it.idEmpresa to it.idInterno, it) }
                continue
            }
            val codigo = alerta.linhaCodigo.trim().uppercase()
            when {
                alerta.linhaId.startsWith("S:") && codigo.isNotEmpty() -> sppo += codigo
                alerta.linhaId == "B:*" -> brtTodos = true
                alerta.linhaId.startsWith("B:") && codigo.isNotEmpty() -> brt += codigo
            }
        }
        return ConsultaAlertas(sppo, if (brtTodos) emptySet() else brt, brtTodos, detro.values.toList())
    }

    fun deveContinuar(inicioMs: Long, agoraMs: Long): Boolean =
        agoraMs - inicioMs in 0 until DURACAO_MAXIMA_MS

    fun intervaloMs(intervaloSegundos: Int): Long =
        intervaloSegundos.coerceAtLeast(INTERVALO_MINIMO_SEGUNDOS) * 1_000L
}

/** Estado que passa do ViewModel para o serviço quando o app vai para segundo plano. */
internal data class AlertasSegundoPlano(
    val dentro: Set<String>,
    val intervaloSegundos: Int
)
