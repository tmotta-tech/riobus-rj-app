package br.com.riobusrj.ui

import androidx.compose.runtime.Immutable
import br.com.riobusrj.BuildConfig
import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.data.model.FaixaHorarioGtfs
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import br.com.riobusrj.data.model.StatusFonte
import br.com.riobusrj.data.model.SegmentoTracado
import br.com.riobusrj.data.model.Veiculo

/**
 * Recortes de [UiState] por área da tela.
 *
 * O motivo é recomposição, não organização. `UiState` tem 36 campos e muda a
 * cada rodada de polling — `atualizando` sozinho alterna duas vezes por ciclo.
 * Enquanto tudo lia o objeto inteiro, cada um desses ticks invalidava o
 * `GoogleMap`, a camada de marcadores e o cabeçalho juntos, mesmo quando
 * nenhum veículo havia mudado de lugar.
 *
 * Cada recorte é derivado com `distinctUntilChanged`, então só emite quando os
 * campos DELE mudam. `@Immutable` diz ao compilador do Compose que comparar por
 * igualdade é suficiente para pular a recomposição.
 */

/** O que a camada de marcadores e o traçado precisam — o caminho quente. */
@Immutable
data class MapaState(
    val veiculos: Map<String, Veiculo> = emptyMap(),
    /** Com filtro por linha: os veículos das outras linhas, desenhados a 25%. */
    val veiculosEsmaecidos: Map<String, Veiculo> = emptyMap(),
    val selecionadas: List<LinhaSelecionada> = emptyList(),
    val ocultarInativos: Boolean = false,
    val semConexao: Boolean = false,
    val filtroLinhaId: String? = null,
    val tracadosAtivos: Boolean = true,
    val tracados: Map<String, List<Pair<Double, Double>>> = emptyMap(),
    val tracadosSentido: Map<String, Map<Int, List<Pair<Double, Double>>>> = emptyMap(),
    val tracadosProjecao: Map<String, List<Pair<Double, Double>>> = emptyMap(),
    val tracadosSentidoProjecao: Map<String, Map<Int, List<Pair<Double, Double>>>> = emptyMap(),
    val tracadosDetro: Map<String, List<SegmentoTracado>> = emptyMap(),
    val velocidadesMedias: Map<String, Double> = emptyMap(),
    val rumosDerivados: Map<String, Float> = emptyMap(),
    val paradasChegada: Map<String, List<ParadaLinhaGtfs>> = emptyMap(),
    val tracadosAlertasDetro: Map<String, List<SegmentoTracado>> = emptyMap(),
    val cartaoProximoAtivo: Boolean = true,
    val dicaMarcarVista: Boolean = true,
    /** Lugares marcados no mapa (avisos DETRO), para desenhar e para o cartão. */
    val locaisMarcados: List<AlertaParada> = emptyList(),
    val transitoAtivo: Boolean = false,
    val projecaoTracado: Boolean = true
)

/** O que o cabeçalho mostra: chips, contagem e estado da coleta. */
@Immutable
data class CabecalhoState(
    val selecionadas: List<LinhaSelecionada> = emptyList(),
    val veiculos: Map<String, Veiculo> = emptyMap(),
    val statusFontes: Map<Fonte, StatusFonte> = emptyMap(),
    val atualizando: Boolean = false,
    val carregandoCatalogo: Boolean = false,
    val semConexao: Boolean = false,
    val filtroLinhaId: String? = null,
    val ultimaAtualizacaoMs: Long? = null,
    val rotasGtfs: Map<String, String> = emptyMap(),
    /** Liga o lembrete "N parados" da linha de status. */
    val ocultarInativos: Boolean = false
)

@Immutable
data class AppState(
    val tema: String = "auto",
    val selecaoCarregada: Boolean = false
)

/** Guia da linha: paradas, faixas de horário e avisos de aproximação. */
@Immutable
data class GuiaState(
    val linhaGuiaId: String? = null,
    val linhaGuiaCodigo: String? = null,
    val linhaGuiaRotulo: String? = null,
    val paradas: List<ParadaLinhaGtfs> = emptyList(),
    val frequencias: List<FaixaHorarioGtfs> = emptyList(),
    /** Último dia (YYYYMMDD) da programação da prefeitura, quando já passou. */
    val programacaoVencidaEm: Int? = null,
    val carregando: Boolean = false,
    val alertas: List<AlertaParada> = emptyList(),
    /** Opção "avisos com o app fechado"; decide o texto de rodapé do guia. */
    val avisosSegundoPlano: Boolean = false,
    /** Linha DETRO: sem paradas; o guia oferece marcar o lugar de embarque. */
    val detro: Boolean = false
)

/**
 * Avisos efêmeros. Separados porque disparam Snackbar em `LaunchedEffect`, e
 * misturá-los ao estado do mapa fazia uma mensagem nova reprocessar a frota.
 */
@Immutable
data class MensagensState(
    val erro: MensagemUi? = null,
    val alertaChegada: MensagemUi? = null,
    /** Texto pronto vindo do servidor; não tem chave de tradução local. */
    val operacional: String? = null,
    /** Esta versão está abaixo da mínima do `/config`: o app pede para atualizar. */
    val atualizacaoObrigatoria: Boolean = false
)

internal fun UiState.paraMapa() = MapaState(
    veiculos = veiculos,
    selecionadas = selecionadas,
    ocultarInativos = ocultarInativos,
    semConexao = semConexao,
    filtroLinhaId = filtroLinhaId,
    tracadosAtivos = tracadosAtivos,
    tracados = tracados,
    tracadosSentido = tracadosSentido,
    tracadosProjecao = tracadosProjecao,
    tracadosSentidoProjecao = tracadosSentidoProjecao,
    tracadosDetro = tracadosDetro,
    velocidadesMedias = velocidadesMedias,
    rumosDerivados = rumosDerivados,
    paradasChegada = paradasChegada,
    tracadosAlertasDetro = tracadosAlertasDetro,
    cartaoProximoAtivo = cartaoProximoAtivo,
    dicaMarcarVista = dicaMarcarVista,
    locaisMarcados = alertasParada.filter { it.localMarcado },
    transitoAtivo = transitoAtivo,
    projecaoTracado = projecaoTracado && projecaoTracadoRemota
)

internal fun UiState.paraCabecalho() = CabecalhoState(
    selecionadas = selecionadas,
    veiculos = veiculos,
    statusFontes = statusFontes,
    atualizando = atualizando,
    carregandoCatalogo = carregandoCatalogo,
    semConexao = semConexao,
    filtroLinhaId = filtroLinhaId,
    ultimaAtualizacaoMs = ultimaAtualizacaoMs,
    rotasGtfs = rotasGtfs,
    ocultarInativos = ocultarInativos
)

internal fun UiState.paraApp() = AppState(
    tema = tema,
    selecaoCarregada = selecaoCarregada
)

internal fun UiState.paraGuia() = GuiaState(
    linhaGuiaId = linhaGuiaId,
    linhaGuiaCodigo = linhaGuiaCodigo,
    linhaGuiaRotulo = linhaGuiaRotulo,
    paradas = paradasGuia,
    frequencias = frequenciasGuia,
    programacaoVencidaEm = programacaoVencidaEm,
    carregando = carregandoGuia,
    alertas = alertasParada,
    avisosSegundoPlano = avisosSegundoPlano,
    detro = linhaGuiaDetro
)

/**
 * Seletor e configurações leem quase tudo de [UiState], menos a frota. Sem
 * este recorte, com uma tela cheia aberta, cada rodada de polling recompunha
 * a lista inteira só porque `veiculos` ou `atualizando` mudaram.
 */
internal fun UiState.paraTelasCheias() = copy(
    veiculos = emptyMap(),
    statusFontes = emptyMap(),
    atualizando = false,
    ultimaAtualizacaoMs = null,
    erro = null,
    velocidadesMedias = emptyMap(),
    rumosDerivados = emptyMap(),
    paradasChegada = emptyMap(),
    alertaChegadaMensagem = null
)

internal fun UiState.paraMensagens(versaoInstalada: Int = BuildConfig.VERSION_CODE) = MensagensState(
    erro = erro,
    alertaChegada = alertaChegadaMensagem,
    operacional = mensagemOperacional,
    atualizacaoObrigatoria = versaoMinimaRemota > versaoInstalada
)

/**
 * Aplica o filtro por linha uma única vez, na derivação do estado.
 *
 * Antes isso era `state.copy(veiculos = ...filterValues { })` dentro do corpo
 * do composable, sem `remember`: com filtro ativo, um mapa novo era alocado a
 * cada recomposição.
 */
internal fun MapaState.filtrado(): MapaState {
    val id = filtroLinhaId ?: return this
    val (daLinha, outras) = veiculos.entries.partition { chaveDaLinha(it.value, selecionadas) == id }
    return copy(
        veiculos = daLinha.associate { it.key to it.value },
        veiculosEsmaecidos = outras.associate { it.key to it.value }
    )
}
