package br.com.riobusrj.data.model

import java.text.Normalizer

public object RotaDetroId {
    private val sufixoServico = Regex("\\s+(?:SAC|SA|AC|A|RAPIDO|\\(RAPIDO\\))\\s*$")
    private val separadorTerminais = Regex("\\s+(?:-|X)\\s+")
    // Compiladas uma vez: normalizar() roda para cada linha do catálogo.
    private val marcasDiacriticas = Regex("\\p{M}+")
    private val espacos = Regex("\\s+")

    fun normalizar(nome: String): String {
        val base = Normalizer.normalize(nome.trim().uppercase(), Normalizer.Form.NFD)
            .replace(marcasDiacriticas, "")
            .replace(sufixoServico, "")
            .replace(espacos, " ")
            .trim()
        val terminais = base.split(separadorTerminais, limit = 2)
        return if (terminais.size == 2) terminais.sorted().joinToString(" <-> ") else base
    }
}
