package br.com.riobusrj.data.repository

import br.com.riobusrj.data.model.LinhaDetro

object CatalogoIntegridade {
    private const val MINIMO_LINHAS = 100
    private const val QUEDA_MAXIMA = 0.05

    fun deveSubstituir(anterior: List<LinhaDetro>, novo: List<LinhaDetro>): Boolean {
        if (novo.size < MINIMO_LINHAS) return false
        if (anterior.isEmpty()) return true
        val minimoAceitavel = anterior.size * (1.0 - QUEDA_MAXIMA)
        return novo.size >= minimoAceitavel
    }
}
