package br.com.riobusrj.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.data.model.FaixaHorarioGtfs
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import br.com.riobusrj.ui.theme.LocalRioBusTokens
import br.com.riobusrj.ui.theme.RioBusType

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LinhaGuiaSheet(
    linha: String,
    paradas: List<ParadaLinhaGtfs>,
    frequencias: List<FaixaHorarioGtfs>,
    alertas: List<AlertaParada>,
    carregando: Boolean,
    onAlternarAlerta: (ParadaLinhaGtfs) -> Unit,
    onFechar: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalRioBusTokens.current
    val grupos = remember(paradas) {
        paradas.groupBy { it.direcaoId to it.destino }
            .entries.sortedBy { it.key.first ?: -1 }
    }
    val alertasIds = remember(alertas) { alertas.map(AlertaParada::stopId).toSet() }

    ModalBottomSheet(
        onDismissRequest = onFechar,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = tokens.sheet,
        shape = RioBusShape.folha,
        dragHandle = { AlcaFolha() },
        modifier = modifier
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.9f).navigationBarsPadding()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Column(
                    Modifier.weight(1f).semantics { heading() }
                ) {
                    Text("Linha $linha", style = RioBusType.tituloFolha, color = tokens.ink)
                    TextoSecundario("Paradas e frequência programada", linhas = 1)
                }
                BotaoIconeCartao(Icons.Default.Close, "Fechar paradas e horários", onFechar)
            }

            when {
                carregando -> CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(32.dp)
                )
                grupos.isEmpty() -> TextoSecundario(
                    "Atualize o catálogo GTFS para consultar paradas e horários desta linha.",
                    estilo = RioBusType.corpo,
                    linhas = 3,
                    modifier = Modifier.padding(24.dp)
                )
                else -> LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp)
                ) {
                    grupos.forEach { (chave, paradasSentido) ->
                        val faixas = frequencias.filter { it.direcaoId == chave.first }
                        item(key = "sentido-${chave.first}-${chave.second}") {
                            CabecalhoSentido(chave.second, faixas)
                        }
                        items(
                            items = paradasSentido,
                            key = { "${it.direcaoId}:${it.stopId}:${it.sequencia}" }
                        ) { parada ->
                            ItemParada(
                                parada = parada,
                                alertaAtivo = parada.stopId in alertasIds,
                                onAlternarAlerta = { onAlternarAlerta(parada) }
                            )
                        }
                    }
                    item {
                        TextoSecundario(
                            "Os avisos funcionam enquanto o RioBus RJ estiver aberto e a linha estiver sendo acompanhada.",
                            linhas = 3,
                            modifier = Modifier.padding(vertical = 10.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CabecalhoSentido(destino: String, faixas: List<FaixaHorarioGtfs>) {
    val resumo = faixas.take(3).joinToString(" · ") { faixa ->
        "${horarioGtfs(faixa.inicioSegundos)}–${horarioGtfs(faixa.fimSegundos)} a cada ${faixa.intervaloSegundos / 60} min"
    }
    Column(Modifier.padding(top = 8.dp, bottom = 2.dp).semantics { heading() }) {
        CabecalhoGrupo(destino.ifBlank { "Sentido não informado" })
        if (resumo.isNotBlank()) TextoSecundario(resumo, linhas = 2)
    }
}

@Composable
private fun ItemParada(
    parada: ParadaLinhaGtfs,
    alertaAtivo: Boolean,
    onAlternarAlerta: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalRioBusTokens.current
    CartaoRioBus(modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(
                (parada.sequencia + 1).toString().padStart(2, '0'),
                style = RioBusType.monoCorpo,
                color = tokens.textMuted,
                modifier = Modifier.size(30.dp)
            )
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(parada.nome, style = RioBusType.tituloItem, color = tokens.ink, maxLines = 2)
                parada.horarioBaseSegundos?.let {
                    TextoSecundario("referência ${horarioGtfs(it)}", linhas = 1)
                }
            }
            BotaoCompacto(
                texto = if (alertaAtivo) "Aviso ligado" else "Avisar",
                onClick = onAlternarAlerta
            )
        }
    }
}

internal fun horarioGtfs(segundos: Int): String {
    val normalizado = segundos.coerceAtLeast(0)
    val horas = (normalizado / 3600) % 24
    val minutos = (normalizado % 3600) / 60
    return "%02d:%02d".format(horas, minutos)
}
