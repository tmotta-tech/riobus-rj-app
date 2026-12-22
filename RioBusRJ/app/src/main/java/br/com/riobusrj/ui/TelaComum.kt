package br.com.riobusrj.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import br.com.riobusrj.R
import br.com.riobusrj.ui.theme.LocalRioBusTokens
import br.com.riobusrj.ui.theme.RioBusType

/**
 * Peças das telas cheias da rodada 4 (seletor e configurações): barra de
 * topo de 56 dp, rótulo de seção e cartão de grupo com raio 16.
 */

internal val RaioGrupo = RoundedCornerShape(16.dp)

/** Barra de topo: voltar em alvo de 48 dp + título Barlow 800 22. */
@Composable
internal fun BarraTopoTela(titulo: String, onVoltar: () -> Unit, modifier: Modifier = Modifier) {
    val tokens = LocalRioBusTokens.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth().height(56.dp).padding(start = 4.dp, end = 8.dp)
    ) {
        val descricao = stringResource(R.string.acao_voltar)
        Surface(
            color = Color.Transparent,
            shape = CircleShape,
            onClick = onVoltar,
            modifier = Modifier.size(48.dp).semantics { contentDescription = descricao }
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = tokens.ink, modifier = Modifier.size(24.dp))
            }
        }
        Spacer(Modifier.width(4.dp))
        Text(
            titulo,
            style = RioBusType.tituloTela,
            color = tokens.ink,
            maxLines = 1,
            modifier = Modifier.weight(1f).semantics { heading() }
        )
    }
}

/** "FAVORITAS", "MAPA": rótulo de 10,5 sp a .14em, com ícone e dica opcionais. */
@Composable
internal fun RotuloSecao(
    texto: String,
    modifier: Modifier = Modifier,
    icone: ImageVector? = null,
    dica: String? = null
) {
    val tokens = LocalRioBusTokens.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, bottom = 8.dp).semantics(mergeDescendants = true) { heading() }
    ) {
        if (icone != null) {
            Icon(icone, null, tint = tokens.textMuted, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
        }
        Text(texto.uppercase(), style = RioBusType.rotuloSecao, color = tokens.textMuted, maxLines = 1)
        Spacer(Modifier.weight(1f))
        if (dica != null) {
            Text(dica, style = RioBusType.dicaSecao, color = tokens.textMuted, maxLines = 1)
        }
    }
}

/** Cartão de grupo: fundo `card`, raio 16, borda de 1,5 dp. */
@Composable
internal fun CartaoGrupo(modifier: Modifier = Modifier, conteudo: @Composable ColumnScope.() -> Unit) {
    val tokens = LocalRioBusTokens.current
    Column(
        modifier
            .fillMaxWidth()
            .background(tokens.card, RaioGrupo)
            .border(BorderStroke(BordaCartao, tokens.border), RaioGrupo),
        content = conteudo
    )
}

/** Separador de 1 dp entre linhas de um grupo. */
@Composable
internal fun SeparadorGrupo() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(LocalRioBusTokens.current.border))
}

/**
 * Chave 52 × 32 da rodada 4. Ligada: trilho `ink` com pino de 22 dp na cor do
 * fundo. Desligada: trilho `alt`, borda de 2 dp `textSecondary`, pino de 14 dp.
 */
@Composable
internal fun ChaveRioBus(ligado: Boolean, onAlternar: () -> Unit, descricao: String) {
    val tokens = LocalRioBusTokens.current
    Box(
        Modifier
            .sizeIn(minWidth = 52.dp, minHeight = 48.dp)
            .toggleable(value = ligado, role = Role.Switch, onValueChange = { onAlternar() })
            .semantics { contentDescription = descricao },
        contentAlignment = Alignment.Center
    ) {
        val trilho = Modifier
            .size(width = 52.dp, height = 32.dp)
            .background(if (ligado) tokens.ink else tokens.cardAlt, CircleShape)
            .then(if (ligado) Modifier else Modifier.border(2.dp, tokens.textSecondary, CircleShape))
        Box(trilho, contentAlignment = if (ligado) Alignment.CenterEnd else Alignment.CenterStart) {
            if (ligado) {
                Box(Modifier.padding(end = 5.dp).size(22.dp).background(tokens.tela, CircleShape))
            } else {
                Box(Modifier.padding(start = 7.dp).size(14.dp).background(tokens.textSecondary, CircleShape))
            }
        }
    }
}
