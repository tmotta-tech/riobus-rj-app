package br.com.riobusrj.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import br.com.riobusrj.R
import br.com.riobusrj.data.model.LinhaSelecionada

/**
 * Confirmação do toque longo no mapa: avisar quando um ônibus DETRO chegar
 * ao lugar tocado. Com mais de uma linha DETRO acompanhada, pergunta qual.
 */
@Composable
internal fun DialogoMarcarLocalDetro(
    linhas: List<LinhaSelecionada.Detro>,
    onConfirmar: (linhaId: String) -> Unit,
    onCancelar: () -> Unit
) {
    var escolhida by remember(linhas) { mutableStateOf(linhas.firstOrNull()?.chaveId) }
    AlertDialog(
        onDismissRequest = onCancelar,
        title = { Text(stringResource(R.string.marcar_titulo)) },
        text = {
            Column {
                Text(stringResource(R.string.marcar_texto))
                if (linhas.size > 1) {
                    Text(
                        stringResource(R.string.marcar_escolher_linha),
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
                    )
                    linhas.forEach { linha ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = escolhida == linha.chaveId,
                                    onClick = { escolhida = linha.chaveId },
                                    role = Role.RadioButton
                                )
                                .padding(vertical = 2.dp)
                        ) {
                            RadioButton(selected = escolhida == linha.chaveId, onClick = null)
                            Text(
                                listOf(linha.codigo, linha.nome).filter { it.isNotBlank() }.distinct().joinToString(" · "),
                                maxLines = 2,
                                modifier = Modifier.padding(start = 8.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { escolhida?.let(onConfirmar) }, enabled = escolhida != null) {
                Text(stringResource(R.string.marcar_confirmar))
            }
        },
        dismissButton = { TextButton(onClick = onCancelar) { Text(stringResource(R.string.marcar_cancelar)) } }
    )
}

/** Tocar no alfinete de um lugar marcado: remover o aviso dali. */
@Composable
internal fun DialogoRemoverLocalDetro(
    nome: String,
    linha: String,
    onRemover: () -> Unit,
    onCancelar: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCancelar,
        title = { Text(stringResource(R.string.remover_local_titulo)) },
        text = { Text(stringResource(R.string.remover_local_texto, linha, nome)) },
        confirmButton = { TextButton(onClick = onRemover) { Text(stringResource(R.string.guia_detro_remover)) } },
        dismissButton = { TextButton(onClick = onCancelar) { Text(stringResource(R.string.marcar_cancelar)) } }
    )
}
