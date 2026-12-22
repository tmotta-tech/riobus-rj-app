package br.com.riobusrj.ui

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import br.com.riobusrj.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.data.model.FaixaHorarioGtfs
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import br.com.riobusrj.ui.theme.LocalRioBusTokens
import br.com.riobusrj.ui.theme.RioBusType

/** Como os avisos de chegada vão funcionar; decide o texto de rodapé do guia. */
internal enum class ModoAvisos { SO_APP_ABERTO, SEGUNDO_PLANO, SEM_PERMISSAO }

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
    modifier: Modifier = Modifier,
    modoAvisos: ModoAvisos = ModoAvisos.SO_APP_ABERTO,
    detro: Boolean = false,
    programacaoVencidaEm: Int? = null,
    onAvisarNaMinhaPosicao: () -> Unit = {},
    onRemoverAlerta: (AlertaParada) -> Unit = {}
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
                    Text(stringResource(R.string.mapa_linha, linha), style = RioBusType.tituloFolha, color = tokens.ink)
                    TextoSecundario(
                        stringResource(if (detro) R.string.guia_detro_subtitulo else R.string.guia_subtitulo),
                        linhas = 1
                    )
                }
                BotaoIconeCartao(Icons.Default.Close, stringResource(R.string.guia_fechar), onFechar)
            }

            when {
                detro -> GuiaDetro(
                    alertas = alertas,
                    modoAvisos = modoAvisos,
                    onAvisarNaMinhaPosicao = onAvisarNaMinhaPosicao,
                    onRemoverAlerta = onRemoverAlerta
                )
                carregando -> CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(32.dp)
                )
                grupos.isEmpty() -> TextoSecundario(
                    stringResource(R.string.guia_sem_gtfs),
                    estilo = RioBusType.corpo,
                    linhas = 3,
                    modifier = Modifier.padding(24.dp)
                )
                else -> LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp)
                ) {
                    programacaoVencidaEm?.let { fim ->
                        item(key = "programacao-vencida") { AvisoProgramacaoVencida(fim) }
                    }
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
                    item { RodapeAvisos(modoAvisos) }
                }
            }
        }
    }
}

@Composable
private fun AvisoProgramacaoVencida(fim: Int) {
    val tokens = LocalRioBusTokens.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(tokens.avisoFundo, RioBusShape.botaoPequeno)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Icon(Icons.Default.Info, null, tint = tokens.avisoTexto, modifier = Modifier.size(18.dp))
        Text(
            stringResource(R.string.guia_programacao_vencida, dataGtfs(fim)),
            style = RioBusType.corpoPequeno,
            color = tokens.avisoTexto,
            modifier = Modifier.weight(1f).padding(start = 10.dp)
        )
    }
}

@Composable
private fun RodapeAvisos(modoAvisos: ModoAvisos) {
    TextoSecundario(
        stringResource(
            when (modoAvisos) {
                ModoAvisos.SO_APP_ABERTO -> R.string.guia_aviso_app_aberto
                ModoAvisos.SEGUNDO_PLANO -> R.string.guia_aviso_segundo_plano
                ModoAvisos.SEM_PERMISSAO -> R.string.guia_aviso_sem_permissao
            }
        ),
        linhas = 3,
        modifier = Modifier.padding(vertical = 10.dp)
    )
}

/**
 * DETRO não tem paradas em nenhuma fonte: em vez da lista de pontos, o guia
 * deixa marcar onde a pessoa vai embarcar — aqui, na posição atual, ou com um
 * toque longo no mapa — e lista os lugares já marcados.
 */
@Composable
private fun GuiaDetro(
    alertas: List<AlertaParada>,
    modoAvisos: ModoAvisos,
    onAvisarNaMinhaPosicao: () -> Unit,
    onRemoverAlerta: (AlertaParada) -> Unit
) {
    val tokens = LocalRioBusTokens.current
    val locais = remember(alertas) { alertas.filter(AlertaParada::localMarcado) }
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
    ) {
        item {
            TextoSecundario(
                stringResource(R.string.guia_detro_explicacao),
                estilo = RioBusType.corpo,
                linhas = 4,
                modifier = Modifier.padding(vertical = 6.dp)
            )
        }
        item {
            BotaoPrimario(
                texto = stringResource(R.string.guia_detro_avisar_aqui),
                onClick = onAvisarNaMinhaPosicao,
                icone = Icons.Default.MyLocation,
                modifier = Modifier.fillMaxWidth()
            )
        }
        item {
            TextoSecundario(
                stringResource(R.string.guia_detro_toque_longo),
                linhas = 2,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }
        if (locais.isNotEmpty()) {
            item {
                Text(
                    stringResource(R.string.guia_detro_marcados),
                    style = RioBusType.tituloItem,
                    color = tokens.ink,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
            items(items = locais, key = AlertaParada::id) { alerta ->
                CartaoRioBus(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Default.Place, null, tint = tokens.ok, modifier = Modifier.size(22.dp))
                        Text(
                            alerta.paradaNome.ifBlank { stringResource(R.string.local_marcado) },
                            style = RioBusType.tituloItem,
                            color = tokens.ink,
                            maxLines = 2,
                            modifier = Modifier.weight(1f).padding(horizontal = 10.dp)
                        )
                        BotaoCompacto(
                            texto = stringResource(R.string.guia_detro_remover),
                            onClick = { onRemoverAlerta(alerta) }
                        )
                    }
                }
            }
        }
        item { RodapeAvisos(modoAvisos) }
    }
}

@Composable
private fun CabecalhoSentido(destino: String, faixas: List<FaixaHorarioGtfs>) {
    val resumo = faixas.take(3).joinToString(" · ") { faixa ->
        "${horarioGtfs(faixa.inicioSegundos)}–${horarioGtfs(faixa.fimSegundos)} a cada ${faixa.intervaloSegundos / 60} min"
    }
    Column(Modifier.padding(top = 8.dp, bottom = 2.dp).semantics { heading() }) {
        CabecalhoGrupo(destino.ifBlank { stringResource(R.string.guia_sentido_desconhecido) })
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
                    TextoSecundario(stringResource(R.string.guia_referencia, horarioGtfs(it)), linhas = 1)
                }
            }
            BotaoCompacto(
                texto = stringResource(if (alertaAtivo) R.string.guia_aviso_ligado else R.string.guia_avisar),
                onClick = onAlternarAlerta
            )
        }
    }
}

/** 20261231 → 31/12/2026. */
internal fun dataGtfs(data: Int): String =
    "%02d/%02d/%04d".format(data % 100, (data / 100) % 100, data / 10_000)

internal fun horarioGtfs(segundos: Int): String {
    val normalizado = segundos.coerceAtLeast(0)
    // GTFS permite horários após meia-noite (por exemplo, 25:05) para
    // representar a continuidade do serviço no dia operacional.
    val horas = normalizado / 3600
    val minutos = (normalizado % 3600) / 60
    return "%02d:%02d".format(horas, minutos)
}
