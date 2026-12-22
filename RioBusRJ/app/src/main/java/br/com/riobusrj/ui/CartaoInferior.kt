package br.com.riobusrj.ui

/** O que ocupa o pé do mapa, acima da barra. Um cartão por vez. */
internal enum class CartaoInferior { VEICULO, SEM_VEICULOS, PROXIMO, FILTRO, NENHUM }

/**
 * Dois cartões empilhados cobriam o mapa. Vence o que responde ao último
 * gesto: o ônibus tocado; depois o aviso de que não há ônibus; depois o
 * próximo no seu ponto; e só então a faixa do filtro — o chip filtrado no
 * cabeçalho já mostra o filtro e desfaz com um toque.
 */
internal fun cartaoInferior(
    veiculoAberto: Boolean,
    semVeiculos: Boolean,
    proximo: Boolean,
    filtro: Boolean
): CartaoInferior = when {
    veiculoAberto -> CartaoInferior.VEICULO
    semVeiculos -> CartaoInferior.SEM_VEICULOS
    proximo -> CartaoInferior.PROXIMO
    filtro -> CartaoInferior.FILTRO
    else -> CartaoInferior.NENHUM
}
