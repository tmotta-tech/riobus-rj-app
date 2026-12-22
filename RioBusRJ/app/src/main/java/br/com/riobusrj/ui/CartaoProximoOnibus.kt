package br.com.riobusrj.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import br.com.riobusrj.R
import br.com.riobusrj.ui.theme.LocalRioBusTokens
import br.com.riobusrj.ui.theme.RioBusType
import br.com.riobusrj.util.CoresLinha
import kotlin.math.roundToInt

/**
 * Cartão fixo com UM ônibus: o das linhas acompanhadas que chega primeiro ao
 * ponto do usuário. Tocar nele seleciona o ônibus e passa a segui-lo no mapa.
 */
@Composable
internal fun CartaoProximoOnibus(
    proximo: ProximoOnibus,
    indice: Int,
    escuro: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalRioBusTokens.current
    val veiculo = proximo.veiculo
    val corArgb = corDoVeiculo(veiculo, indice, escuro)
    val metros = proximo.ponto.metrosUsuarioAoPonto.roundToInt()
    val nomeLugar = when (proximo.alvo) {
        AlvoProximo.PARADA -> proximo.ponto.parada.nome
        AlvoProximo.LOCAL_MARCADO -> proximo.ponto.parada.nome.ifBlank { stringResource(R.string.local_marcado) }
        AlvoProximo.PERCURSO -> stringResource(R.string.proximo_no_percurso)
    }
    val descricao = stringResource(
        R.string.proximo_descricao, veiculo.linhaCodigo, proximo.faixa.texto, nomeLugar
    )
    CartaoRioBus(
        elevacao = 8.dp,
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = descricao }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            LinhaBadge(
                texto = veiculo.linhaCodigo,
                cor = Color(corArgb),
                corTexto = Color(CoresLinha.textoSobre(corArgb)),
                shape = RioBusShape.badgeCartao,
                estilo = RioBusType.badgeCartao,
                larguraMinima = 56.dp,
                altura = 44.dp,
                operadora = rotuloOperadora(veiculo.fonte)
            )
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                RotuloMetrica(stringResource(R.string.proximo_rotulo))
                ValorMetrica(valor = proximo.faixa.texto, unidade = "min")
                TextoSecundario(
                    if (proximo.alvo == AlvoProximo.PERCURSO) {
                        // DETRO sem lugar marcado: o próprio cartão ensina o gesto.
                        stringResource(R.string.proximo_marque_seu_ponto)
                    } else {
                        stringResource(R.string.proximo_ponto, nomeLugar, metros)
                    }
                )
            }
            Icon(Icons.Default.ChevronRight, null, tint = tokens.textSecondary)
        }
    }
}
