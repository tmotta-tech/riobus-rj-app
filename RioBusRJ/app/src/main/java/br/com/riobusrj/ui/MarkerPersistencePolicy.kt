package br.com.riobusrj.ui

import br.com.riobusrj.data.model.Veiculo

private const val INATIVO_APOS_MS = 3 * 60_000L

internal fun selecionarMarcadores(
    veiculos: Collection<Veiculo>,
    ocultarInativos: Boolean,
    agoraMs: Long
): List<Veiculo> = veiculos.filter { veiculo ->
    !ocultarInativos || agoraMs - veiculo.recebidoEmMs <= INATIVO_APOS_MS
}

internal fun alphaMarcador(veiculo: Veiculo, agoraMs: Long): Float {
    val idadeRecebimento = (agoraMs - veiculo.recebidoEmMs).coerceAtLeast(0)
    return when {
        idadeRecebimento > 5 * 60_000 -> 0.35f
        idadeRecebimento > 2 * 60_000 -> 0.6f
        else -> 1f
    }
}
