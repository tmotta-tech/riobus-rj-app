package br.com.riobusrj.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import br.com.riobusrj.alerta.AlertasSegundoPlano
import br.com.riobusrj.BuildConfig
import br.com.riobusrj.RioBusApp
import br.com.riobusrj.data.local.FavoritosStore
import br.com.riobusrj.data.model.AppConfigRemota
import br.com.riobusrj.data.local.RetratoFrotaRepo
import br.com.riobusrj.data.local.RetratoFrotaVazio
import br.com.riobusrj.data.source.AppConfigParser
import br.com.riobusrj.data.local.mesclarRetrato
import br.com.riobusrj.alerta.ConsultaAlertas
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.StatusFonte
import br.com.riobusrj.data.model.LinhaDetro
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.model.FaixaHorarioGtfs
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.data.model.SegmentoTracado
import br.com.riobusrj.util.NomeDeLugar
import br.com.riobusrj.util.NomeDeLugarGeocoder
import br.com.riobusrj.data.repository.CatalogoRepo
import br.com.riobusrj.data.repository.EmptyTracadoRepo
import br.com.riobusrj.data.repository.FavoritosRepo
import br.com.riobusrj.data.repository.GtfsRepo
import br.com.riobusrj.data.repository.TracadoRepo
import br.com.riobusrj.data.repository.VeiculosRepo
import br.com.riobusrj.util.EstadoRede
import br.com.riobusrj.util.RedeMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class UiState(
    val selecaoCarregada: Boolean = false,
    val selecionadas: List<LinhaSelecionada> = emptyList(),
    val veiculos: Map<String, Veiculo> = emptyMap(),   // chave -> veículo
    val catalogoDetro: List<LinhaDetro> = emptyList(),
    val carregandoCatalogo: Boolean = false,
    val redeMedida: Boolean = false,
    val semConexao: Boolean = false,
    val ultimaAtualizacaoMs: Long? = null,
    val erro: MensagemUi? = null,
    val atualizando: Boolean = false,
    val statusFontes: Map<Fonte, StatusFonte> = emptyMap(),
    // ---- GTFS (nomes de linhas municipais) ----
    val rotasGtfs: Map<String, String> = emptyMap(),   // código -> nome
    val baixandoGtfs: Boolean = false,
    val gtfsIdadeDias: Long? = null,
    val avisoGtfs: MensagemUi? = null,
    val confirmarGtfsRedeMedida: Boolean = false,      // pede confirmação p/ 25 MB em 4G
    // ---- aparência ----
    val tema: String = "auto", // auto | claro | escuro
    /** Esconde do mapa veículos sem ping recente (desligados/estacionados). */
    val ocultarInativos: Boolean = false,
    /** Mostra os traçados GTFS quando houver uma seleção elegível. */
    val tracadosAtivos: Boolean = true,
    /** Modo extra: traçados de todas as linhas selecionadas, não só até três. */
    val tracadosTodasLinhas: Boolean = false,
    /** Velocidade média recente por chave de veículo, para a previsão de chegada. */
    val velocidadesMedias: Map<String, Double> = emptyMap(),
    /** Rumo tirado das últimas posições, para quando o GPS não manda o dele. */
    val rumosDerivados: Map<String, Float> = emptyMap(),
    /** Paradas GTFS das linhas cujo ônibus foi aberto, para prever a chegada ao ponto. */
    val paradasChegada: Map<String, List<ParadaLinhaGtfs>> = emptyMap(),
    /** Camada de trânsito do Google por baixo dos ônibus. */
    val transitoAtivo: Boolean = false,
    /** Ônibus andando sobre o traçado entre uma posição e outra (Opções › Mapa). */
    val projecaoTracado: Boolean = true,
    /** Traçados DETRO das linhas com lugar marcado, pela chave da linha (independem da seleção). */
    val tracadosAlertasDetro: Map<String, List<SegmentoTracado>> = emptyMap(),
    /** Traçados GTFS extras só para projeção no mapa quando há >3 linhas ou traçados ocultos. */
    val tracadosProjecao: Map<String, List<Pair<Double, Double>>> = emptyMap(),
    val tracadosSentidoProjecao: Map<String, Map<Int, List<Pair<Double, Double>>>> = emptyMap(),
    /** Avisos de proximidade por notificação com o app fechado (Opções). */
    val avisosSegundoPlano: Boolean = false,
    /** Opção "economizar dados móveis": em rede medida, consulta a cada 30 s. */
    val economizarDadosMoveis: Boolean = false,
    /** Opção "continuar atualizando por 3 min ao sair" (AtualizacaoAoSairService). */
    val atualizarAoSair: Boolean = false,
    /** Cartão "Próximo no seu ponto" (Opções); há quem prefira o mapa limpo. */
    val cartaoProximoAtivo: Boolean = true,
    /** Novidades da versão a mostrar uma vez depois de atualizar; null, nada. */
    val novidades: NotasDaVersao? = null,
    /** Começa "vista" para a dica não piscar antes de a preferência chegar. */
    val dicaMarcarVista: Boolean = true,
    /** Linhas já acompanhadas, mais recente primeiro (grupo Favoritas do seletor). */
    val favoritas: List<LinhaSelecionada> = emptyList(),
    /** Códigos municipais com parada a até 500 m do usuário (grupo Perto de você). */
    val linhasPerto: List<String> = emptyList(),
    /** Abre o mapa na posição do usuário; senão, onde parou. */
    val abrirNaLocalizacao: Boolean = true,
    val intervaloMinimoRemotoSegundos: Int = 15,
    val gtfsMaxAgeDias: Long = 30,
    val fontesHabilitadas: Set<Fonte> = Fonte.entries.toSet(),
    val mensagemOperacional: String? = null,
    /** versionCode mínimo pedido pelo `/config`; 0 = sem mínimo. */
    val versaoMinimaRemota: Int = 0,
    /** O servidor pode desligar a projeção sobre o traçado sem versão nova. */
    val projecaoTracadoRemota: Boolean = true,
    val filtroLinhaId: String? = null,
    /** Traçados indexados pela identidade estável da linha selecionada. */
    val tracados: Map<String, List<Pair<Double, Double>>> = emptyMap(),
    /** Mesma chave de [tracados]: `direction_id` → shape daquele sentido, para o ônibus andar. */
    val tracadosSentido: Map<String, Map<Int, List<Pair<Double, Double>>>> = emptyMap(),
    /** Segmentos DETRO indexados pela seleção; cada sentido permanece separado. */
    val tracadosDetro: Map<String, List<SegmentoTracado>> = emptyMap(),
    val linhaGuiaId: String? = null,
    val linhaGuiaCodigo: String? = null,
    val linhaGuiaRotulo: String? = null,
    /** Guia de linha DETRO: sem paradas, oferece marcar o lugar de embarque. */
    val linhaGuiaDetro: Boolean = false,
    val paradasGuia: List<ParadaLinhaGtfs> = emptyList(),
    val frequenciasGuia: List<FaixaHorarioGtfs> = emptyList(),
    val programacaoVencidaEm: Int? = null,
    val carregandoGuia: Boolean = false,
    val alertasParada: List<AlertaParada> = emptyList(),
    val alertaChegadaMensagem: MensagemUi? = null
)

/**
 * Polling adaptativo pelo intervalo escolhido (15/30/60s); ambos os ciclos
 * dobram em rede medida, com refresh imediato ao reconectar, auto-sync de
 * catálogos em Wi-Fi e
 * expiração de veículos por ausência nas respostas (não pelo timestamp do GPS).
 *
 * Concorrência: todo o estado muda via _state.update {} (atômico) e só UMA
 * rodada de atualização roda por vez (atualizacaoJob) — polling, reconexão e
 * ação manual não se sobrepõem perdendo escrita um do outro.
 */
class MainViewModel(
    private val veiculosRepo: VeiculosRepo,
    private val catalogoRepo: CatalogoRepo,
    private val gtfsRepo: GtfsRepo,
    private val favoritosStore: FavoritosRepo,
    private val networkMonitor: RedeMonitor,
    private val tracadoRepo: TracadoRepo = EmptyTracadoRepo,
    /** Nome da rua do lugar marcado no DETRO; null deixa "Local marcado". */
    nomeDeLugar: NomeDeLugar = NomeDeLugar { _, _ -> null },
    /** Guarda as previsões já conferidas com a chegada real ([AvaliadorPrevisoes]). */
    registrarPrecisao: suspend (List<RegistroPrevisao>) -> Unit = {},
    /** Última frota vista, para reabrir com os ônibus na tela ([RetratoFrotaRepo]). */
    private val retratoFrota: RetratoFrotaRepo = RetratoFrotaVazio,
    /** Com servidor configurado, a rodada pede tudo a ele; sem, vai direto à API ITS. */
    workerHabilitado: Boolean = BuildConfig.WORKER_URL.isNotBlank(),
    /**
     * Onde roda o cálculo de cada rodada (redução da frota, médias, alertas).
     * Os testes passam o dispatcher deles para o tempo virtual controlar tudo.
     */
    private val calculo: CoroutineDispatcher = Dispatchers.Default,
    // Relógio injetável: os testes controlam o tempo sem esperar de verdade.
    private val agoraMs: () -> Long = System::currentTimeMillis
) : ViewModel() {

    private val _state = MutableStateFlow(UiState())

    /**
     * Estado completo. Continua existindo para a folha do seletor, que
     * legitimamente lê quase tudo e não está no caminho quente.
     */
    val state: StateFlow<UiState> = _state.asStateFlow()

    /**
     * Recortes por área da tela.
     *
     * `UiState` muda a cada rodada de polling — `atualizando` sozinho alterna
     * duas vezes por ciclo. Sem estes recortes, cada tick invalidava o
     * `GoogleMap`, os marcadores e o cabeçalho juntos, mesmo sem nenhum veículo
     * ter mudado de lugar. `distinctUntilChanged` corta na fonte.
     *
     * `SharingStarted.WhileSubscribed(5_000)` mantém o valor durante uma
     * rotação de tela sem recomputar, e para quando ninguém mais observa.
     *
     * Derivar e comparar (mapas de veículos inteiros) roda em `Default`: em
     * `Main.immediate` isso acontecia a cada `_state.update`, dentro do quadro.
     */
    private fun <T> fatia(seletor: (UiState) -> T): StateFlow<T> = _state
        .map(seletor)
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), seletor(_state.value))

    val mapa: StateFlow<MapaState> = fatia { it.paraMapa().filtrado() }
    val cabecalho: StateFlow<CabecalhoState> = fatia(UiState::paraCabecalho)
    val guia: StateFlow<GuiaState> = fatia(UiState::paraGuia)
    val mensagens: StateFlow<MensagensState> = fatia { it.paraMensagens() }
    val app: StateFlow<AppState> = fatia(UiState::paraApp)
    /** Seletor e configurações: tudo menos a frota (ver [paraTelasCheias]). */
    val telasCheias: StateFlow<UiState> = fatia(UiState::paraTelasCheias)

    private var pollingJob: Job? = null
    private var atualizacaoJob: Job? = null
    private var catalogoJob: Job? = null
    private var detroRefreshJob: Job? = null
    private var tracadoJob: Job? = null
    private var autoSyncRetryJob: Job? = null
    private var selecaoJob: Job? = null
    private var autoSyncFeito = false
    private var autoSyncLeveFeito = false
    private var selectionGeneration = 0L
    private var atualizacaoPendenteDetro = false
    private var atualizacaoPendentePrefeitura = false

    /**
     * Sinal para o laço de polling reavaliar antes do prazo. `tryEmit` com
     * buffer de 1 nunca bloqueia nem suspende: se ninguém estiver esperando, a
     * próxima volta do laço já lê o estado novo de qualquer forma.
     */
    private val acordarPolling = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Momento do último SUCESSO no SPPO → base da janela adaptativa. */
    private var ultimoSucessoSppoMs: Long = 0

    private val fleetCollector = MainViewModelFleetCollector(
        veiculosRepo = veiculosRepo,
        agoraMs = agoraMs,
        workerHabilitado = workerHabilitado
    )
    private val frotaReducer = FrotaStateReducer(agoraMs)
    private val historicoPosicoes = HistoricoPosicoes()
    private val guiaLinha = MainViewModelGuia(_state, viewModelScope, gtfsRepo)
    private val avisosChegada = MainViewModelAvisos(
        state = _state,
        escopo = viewModelScope,
        favoritosStore = favoritosStore,
        tracadoRepo = tracadoRepo,
        nomeDeLugar = nomeDeLugar,
        registrarPrecisao = registrarPrecisao,
        calculo = calculo,
        agoraMs = agoraMs
    )

    init {
        selecaoJob = viewModelScope.launch {
            // Migra favoritos antigos: dedupe por chaveId E remove o clone
            // municipal criado quando a busca ainda oferecia "Acompanhar
            // linha 417T" para códigos que na verdade são DETRO
            val brutos = favoritosStore.favoritos.first().distinctBy { it.chaveId }
            val codigosDetro = brutos.filterIsInstance<LinhaSelecionada.Detro>()
                .map { it.codigo.uppercase() }.toSet()
            val favs = brutos.filterNot {
                it is LinhaSelecionada.Sppo && it.codigo.uppercase() in codigosDetro
            }
            // Regrava o armazenamento real no formato ordenado; instalações
            // antigas usavam Set e perdiam qual linha controla o traçado.
            if (favoritosStore is FavoritosStore || favs.size != brutos.size) {
                salvarFavoritosResiliente(favs)
            }
            val mudou = publicarSelecao(favs)
            _state.update { it.copy(selecaoCarregada = true) }
            restaurarRetrato()
            carregarTracado()
            if (mudou && LinhaSelecaoPolicy.resolverDetro(favs, _state.value.catalogoDetro).isNotEmpty()) {
                solicitarAtualizacaoDetro()
            }
        }
        viewModelScope.launch {
            favoritosStore.tema.collect { t ->
                _state.update { it.copy(tema = t) }
            }
        }
        viewModelScope.launch {
            favoritosStore.ocultarInativos.collect { v ->
                _state.update { it.copy(ocultarInativos = v) }
            }
        }
        viewModelScope.launch {
            favoritosStore.tracadosAtivos.collect { v ->
                _state.update { it.copy(tracadosAtivos = v) }
                carregarTracado()
            }
        }
        viewModelScope.launch {
            favoritosStore.tracadosTodasLinhas.collect { v ->
                _state.update { it.copy(tracadosTodasLinhas = v) }
                carregarTracado()
            }
        }
        viewModelScope.launch {
            favoritosStore.transitoAtivo.collect { v ->
                _state.update { it.copy(transitoAtivo = v) }
            }
        }
        viewModelScope.launch {
            favoritosStore.projecaoTracado.collect { v ->
                _state.update { it.copy(projecaoTracado = v) }
                carregarTracado()
            }
        }
        viewModelScope.launch {
            favoritosStore.cartaoProximoAtivo.collect { v -> _state.update { it.copy(cartaoProximoAtivo = v) } }
        }
        viewModelScope.launch {
            favoritosStore.dicaMarcarVista.collect { v -> _state.update { it.copy(dicaMarcarVista = v) } }
        }
        viewModelScope.launch {
            favoritosStore.avisosSegundoPlano.collect { v ->
                _state.update { it.copy(avisosSegundoPlano = v) }
            }
        }
        viewModelScope.launch {
            favoritosStore.atualizarAoSair.collect { v ->
                _state.update { it.copy(atualizarAoSair = v) }
            }
        }
        viewModelScope.launch {
            favoritosStore.economizarDadosMoveis.collect { v ->
                _state.update { it.copy(economizarDadosMoveis = v) }
                acordarPolling.tryEmit(Unit)
            }
        }
        viewModelScope.launch {
            favoritosStore.favoritas.collect { v -> _state.update { it.copy(favoritas = v) } }
        }
        viewModelScope.launch {
            favoritosStore.abrirNaLocalizacao.collect { v -> _state.update { it.copy(abrirNaLocalizacao = v) } }
        }
        viewModelScope.launch {
            favoritosStore.alertas.collect { alertas ->
                avisosChegada.aoCarregarAlertas(alertas)
                // O aviso precisa das paradas da linha para saber o sentido.
                alertas.forEach { alerta ->
                    AlertaChegadaPolicy.fonteDoAlerta(alerta)?.let { guiaLinha.carregarParadas(it, alerta.linhaCodigo) }
                }
            }
        }
        viewModelScope.launch {
            var estavaSemConexao = false
            networkMonitor.estado.collect { rede: EstadoRede ->
                _state.update {
                    it.copy(redeMedida = rede.medida, semConexao = !rede.conectado)
                }
                acordarPolling.tryEmit(Unit)
                // Reconectou → não espera o próximo ciclo. Só com o polling
                // ativo: este coletor vive no viewModelScope e continua rodando
                // em segundo plano, então sem esta condição uma rede instável
                // (metrô, elevador) gastava dados com a tela apagada. Ao voltar
                // ao primeiro plano, iniciarPolling() já busca de imediato.
                if (estavaSemConexao && rede.conectado && pollingJob?.isActive == true) {
                    atualizarAgora()
                }
                // A condição de Wi-Fi mora dentro de sincronizarEmWifi(), para
                // que iniciarPolling() possa reavaliá-la sem duplicar a regra.
                sincronizarEmWifi()
                estavaSemConexao = !rede.conectado
            }
        }
        carregarCatalogo()
        carregarConfiguracaoRemota()
        viewModelScope.launch {
            _state.update {
                it.copy(rotasGtfs = gtfsRepo.indiceLocal(), gtfsIdadeDias = gtfsRepo.idadeDias())
            }
            atualizarServicosSppo()
        }
    }

    /**
     * Tabela serviço → route_id da frota ao vivo, que acha no GTFS as linhas
     * renumeradas depois da última publicação (ver AliasesSppo). Muda só
     * quando a Prefeitura renumera linhas: uma consulta a cada 12 h basta.
     */
    private suspend fun atualizarServicosSppo() {
        val ultima = gtfsRepo.servicosSppoAtualizadoEm()
        if (ultima != null && agoraMs() - ultima in 0 until INTERVALO_SERVICOS_SPPO_MS) return
        val servicos = try {
            veiculosRepo.buscarServicosSppo()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return
        if (!gtfsRepo.salvarServicosSppo(servicos)) return
        _state.update { it.copy(rotasGtfs = gtfsRepo.indiceLocal(), paradasChegada = emptyMap()) }
        enriquecerNomes()
        carregarTracado()
        carregarParadasDasSelecionadas()
    }

    /**
     * Primeiro a última configuração boa guardada (vale offline e enquanto o
     * `/config` não responde: uma função desligada pelo servidor continua
     * desligada), depois a do servidor, que é guardada para a próxima vez.
     */
    private fun carregarConfiguracaoRemota() {
        viewModelScope.launch {
            try {
                favoritosStore.configRemotaSalva.first()
                    ?.let(AppConfigParser::parse)
                    ?.let(::aplicarConfigRemota)
                val config = veiculosRepo.buscarConfigApp() ?: return@launch
                aplicarConfigRemota(config)
                favoritosStore.salvarConfigRemota(AppConfigParser.paraJson(config))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Configuração remota é opcional: defaults locais preservam o app.
            }
        }
    }

    private fun aplicarConfigRemota(config: AppConfigRemota) {
        _state.update { estado ->
            estado.copy(
                intervaloMinimoRemotoSegundos = config.intervaloMinimoSegundos,
                gtfsMaxAgeDias = config.gtfsMaxAgeDias,
                fontesHabilitadas = config.fontesHabilitadas,
                mensagemOperacional = config.mensagem,
                versaoMinimaRemota = config.versaoMinima,
                projecaoTracadoRemota = config.funcoes.projecaoTracado,
                veiculos = estado.veiculos.filterValues { it.fonte in config.fontesHabilitadas },
                statusFontes = estado.statusFontes.filterKeys { it in config.fontesHabilitadas }
            )
        }
        acordarPolling.tryEmit(Unit)
    }

    /**
     * Auto-sync (1x por sessão com o app à frente):
     * - Leve (catálogo DETRO se vencido — poucos KB): roda em qualquer rede conectada (Wi-Fi ou 4G/5G).
     * - Pesado (GTFS ~25 MB se ausente/vencido): roda somente em Wi-Fi não-medido.
     */
    private fun sincronizarEmWifi() {
        if (pollingJob?.isActive != true) return
        val rede = _state.value
        if (rede.semConexao) return
        val fazerLeve = !autoSyncLeveFeito
        val fazerGtfs = !rede.redeMedida && !autoSyncFeito
        if (!fazerLeve && !fazerGtfs) return
        if (fazerLeve) autoSyncLeveFeito = true
        if (fazerGtfs) autoSyncFeito = true
        viewModelScope.launch {
            if (fazerGtfs && gtfsRepo.deveVerificar(_state.value.gtfsMaxAgeDias) && !_state.value.baixandoGtfs) {
                baixarGtfs()
            }
            if (fazerLeve && catalogoRepo.cacheVencido()) {
                carregarCatalogo(forcarRede = true)
            }
        }
    }

    fun carregarCatalogo(forcarRede: Boolean = false) {
        if (catalogoJob?.isActive == true) return
        catalogoJob = viewModelScope.launch {
            _state.update { it.copy(carregandoCatalogo = true) }
            try {
                val cat = catalogoRepo.obterCatalogo(forcarRede)
                var deveAtualizarDetro = false
                var selecaoEnriquecidaParaSalvar: List<LinhaSelecionada>? = null
                _state.update { estado ->
                    val antes = LinhaSelecaoPolicy.resolverDetro(estado.selecionadas, estado.catalogoDetro)
                        .map { it.idEmpresa to it.idInterno }.toSet()
                    val selecaoEnriquecida = LinhaSelecaoPolicy.enriquecerIdsDetro(
                        estado.selecionadas,
                        cat
                    )
                    val depois = LinhaSelecaoPolicy.resolverDetro(selecaoEnriquecida, cat)
                        .map { it.idEmpresa to it.idInterno }.toSet()
                    deveAtualizarDetro = depois.isNotEmpty() && depois != antes
                    if (selecaoEnriquecida != estado.selecionadas) {
                        selecaoEnriquecidaParaSalvar = selecaoEnriquecida
                    }
                    estado.copy(
                        catalogoDetro = cat,
                        selecionadas = selecaoEnriquecida,
                        veiculos = LinhaSelecaoPolicy.podar(estado.veiculos, selecaoEnriquecida)
                    )
                }
                selecaoEnriquecidaParaSalvar?.let {
                    selectionGeneration++
                    salvarFavoritosResiliente(it)
                }
                if (deveAtualizarDetro) {
                    solicitarAtualizacaoDetro()
                }
                if (cat.isEmpty()) agendarRetryAutoSync()
                // A seleção DETRO pode ter sido hidratada antes do catálogo;
                // só agora existem IDs internos para buscar sua geometria.
                carregarTracado()
            } finally {
                _state.update { it.copy(carregandoCatalogo = false) }
                catalogoJob = null
            }
        }
    }

    // ---- GTFS ----

    fun baixarGtfs(confirmadoEmRedeMedida: Boolean = false) {
        val s = _state.value
        if (s.baixandoGtfs) return
        if (s.redeMedida && !confirmadoEmRedeMedida) {
            _state.update { it.copy(confirmarGtfsRedeMedida = true) }
            return
        }
        _state.update {
            it.copy(baixandoGtfs = true, avisoGtfs = null, confirmarGtfsRedeMedida = false)
        }
        viewModelScope.launch {
            try {
                val resultado = gtfsRepo.verificarEAtualizar()
                _state.update {
                    it.copy(
                        rotasGtfs = resultado.indice,
                        // Idade do CONTEÚDO, não "acabou de baixar": em 304 nada
                        // mudou, e mesmo em 200 o feed pode já vir com dias.
                        gtfsIdadeDias = gtfsRepo.idadeDias(),
                        baixandoGtfs = false,
                        avisoGtfs = if (resultado.modificado) {
                            MensagemUi.CatalogoAtualizado(resultado.indice.size)
                        } else {
                            MensagemUi.CatalogoJaAtualizado
                        }
                    )
                }
                if (resultado.modificado) {
                    guiaLinha.esquecerParadas()
                    enriquecerNomes()
                    carregarTracado()
                    carregarParadasDasSelecionadas()
                    guiaLinha.carregarParadasDosAlertas()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                agendarRetryAutoSync()
                _state.update {
                    it.copy(
                        baixandoGtfs = false,
                        avisoGtfs = MensagemUi.FalhaCatalogo(e.message)
                    )
                }
            }
        }
    }

    private fun agendarRetryAutoSync() {
        if (autoSyncRetryJob?.isActive == true) return
        autoSyncRetryJob = viewModelScope.launch {
            delay(5 * 60_000)
            val rede = _state.value
            if (!rede.semConexao) {
                autoSyncLeveFeito = false
                if (!rede.redeMedida) autoSyncFeito = false
                sincronizarEmWifi()
            }
        }
    }

    fun limparAvisoGtfs() {
        _state.update { it.copy(avisoGtfs = null, confirmarGtfsRedeMedida = false) }
    }

    private fun solicitarAtualizacaoDetro() {
        if (atualizarAgora(incluirDetro = true, incluirPrefeitura = false)) return
        val rodadaAtual = atualizacaoJob?.takeIf { it.isActive } ?: return
        if (detroRefreshJob?.isActive == true) return
        detroRefreshJob = viewModelScope.launch {
            rodadaAtual.join()
            atualizarAgora(incluirDetro = true, incluirPrefeitura = false)
        }
    }

    /** Aplica nomes do GTFS aos veículos SPPO/BRT já no mapa. */
    private fun enriquecerNomes() {
        _state.update { s ->
            if (s.rotasGtfs.isEmpty()) return@update s
            s.copy(veiculos = s.veiculos.mapValues { (_, v) ->
                if (v.fonte != Fonte.DETRO && v.linhaNome == null) {
                    s.rotasGtfs[v.linhaCodigo.uppercase()]?.let { v.copy(linhaNome = it) } ?: v
                } else v
            })
        }
    }

    // ---- aparência ----

    fun alternarOcultarInativos() {
        val novo = !_state.value.ocultarInativos
        _state.update { it.copy(ocultarInativos = novo) }
        viewModelScope.launch { favoritosStore.salvarOcultarInativos(novo) }
    }

    fun alternarTracados() {
        val novo = !_state.value.tracadosAtivos
        _state.update { it.copy(tracadosAtivos = novo) }
        viewModelScope.launch { favoritosStore.salvarTracadosAtivos(novo) }
        carregarTracado()
    }

    fun alternarTransito() {
        val novo = !_state.value.transitoAtivo
        _state.update { it.copy(transitoAtivo = novo) }
        viewModelScope.launch { favoritosStore.salvarTransitoAtivo(novo) }
    }

    fun alternarProjecaoTracado() {
        val novo = !_state.value.projecaoTracado
        _state.update { it.copy(projecaoTracado = novo) }
        viewModelScope.launch { favoritosStore.salvarProjecaoTracado(novo) }
    }

    fun alternarTracadosTodasLinhas() {
        val novo = !_state.value.tracadosTodasLinhas
        _state.update { it.copy(tracadosTodasLinhas = novo) }
        viewModelScope.launch { favoritosStore.salvarTracadosTodasLinhas(novo) }
        carregarTracado()
    }

    fun alternarCartaoProximo() {
        val novo = !_state.value.cartaoProximoAtivo
        _state.update { it.copy(cartaoProximoAtivo = novo) }
        viewModelScope.launch { favoritosStore.salvarCartaoProximoAtivo(novo) }
    }

    /**
     * Depois de uma atualização, as novidades desta versão aparecem uma vez.
     * Instalação nova não vê: para quem nunca usou, tudo é novidade.
     */
    fun verificarNovidades(versionCode: Int, instalacaoNova: Boolean) {
        viewModelScope.launch {
            val vista = favoritosStore.ultimaVersaoVista.first()
            val notas = notasDaVersao(versionCode)
            if (notas != null && deveMostrarNovidades(vista, versionCode, instalacaoNova)) {
                _state.update { it.copy(novidades = notas) }
            } else if (vista != versionCode) {
                favoritosStore.salvarUltimaVersaoVista(versionCode)
            }
        }
    }

    fun novidadesVistas() {
        val notas = _state.value.novidades ?: return
        _state.update { it.copy(novidades = null) }
        viewModelScope.launch { favoritosStore.salvarUltimaVersaoVista(notas.versionCode) }
    }

    /** A dica do toque longo aparece uma vez só. */
    fun dicaMarcarMostrada() {
        _state.update { it.copy(dicaMarcarVista = true) }
        viewModelScope.launch { favoritosStore.salvarDicaMarcarVista() }
    }

    fun alternarAtualizarAoSair() {
        val novo = !_state.value.atualizarAoSair
        _state.update { it.copy(atualizarAoSair = novo) }
        viewModelScope.launch { favoritosStore.salvarAtualizarAoSair(novo) }
    }

    /**
     * O que o serviço de 3 min consulta depois de o mapa sair da tela: as
     * linhas selecionadas agora. Nulo com a opção desligada ou sem linhas.
     */
    internal fun consultaAoSair(): ConsultaAlertas? {
        val estado = _state.value
        if (!estado.atualizarAoSair || estado.selecionadas.isEmpty()) return null
        val brts = estado.selecionadas.filterIsInstance<LinhaSelecionada.Brt>()
        return ConsultaAlertas(
            sppo = estado.selecionadas.filterIsInstance<LinhaSelecionada.Sppo>().map { it.codigo.uppercase() }.toSet(),
            brtCodigos = brts.mapNotNull { it.codigo?.uppercase() }.toSet(),
            brtTodos = brts.any { it.codigo == null },
            detro = LinhaSelecaoPolicy.resolverDetro(estado.selecionadas, estado.catalogoDetro)
        )
    }

    fun alternarEconomizarDadosMoveis() {
        val novo = !_state.value.economizarDadosMoveis
        _state.update { it.copy(economizarDadosMoveis = novo) }
        acordarPolling.tryEmit(Unit)
        viewModelScope.launch { favoritosStore.salvarEconomizarDadosMoveis(novo) }
    }

    /** A permissão de notificação é resolvida pela tela antes de ligar. */
    fun definirAvisosSegundoPlano(ligado: Boolean) {
        _state.update { it.copy(avisosSegundoPlano = ligado) }
        viewModelScope.launch { favoritosStore.salvarAvisosSegundoPlano(ligado) }
    }

    fun definirFiltroLinha(linha: LinhaSelecionada?) {
        _state.update { estado ->
            estado.copy(filtroLinhaId = if (estado.filtroLinhaId == linha?.chaveId) null else linha?.chaveId)
        }
        carregarTracado()
    }

    /** Cicla auto → escuro → claro → auto. */
    fun definirTema(tema: String) {
        val valido = tema.takeIf { it in setOf("auto", "claro", "escuro") } ?: return
        _state.update { it.copy(tema = valido) }
        viewModelScope.launch { favoritosStore.salvarTema(valido) }
    }

    fun alternarAbrirNaLocalizacao() {
        val novo = !_state.value.abrirNaLocalizacao
        _state.update { it.copy(abrirNaLocalizacao = novo) }
        viewModelScope.launch { favoritosStore.salvarAbrirNaLocalizacao(novo) }
    }

    /** Preenche "Perto de você" com as linhas que param a até 500 m. */
    fun buscarLinhasPerto(latitude: Double, longitude: Double) {
        viewModelScope.launch {
            val codigos = try {
                gtfsRepo.linhasPerto(latitude, longitude, RAIO_PERTO_METROS)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            _state.update { it.copy(linhasPerto = codigos.take(MAX_LINHAS_PERTO)) }
        }
    }

    fun alternarTema() {
        val novo = when (_state.value.tema) {
            "auto" -> "escuro"
            "escuro" -> "claro"
            else -> "auto"
        }
        _state.update { it.copy(tema = novo) }
        viewModelScope.launch { favoritosStore.salvarTema(novo) }
    }

    // ---- seleção de linhas ----

    fun alternarLinha(linha: LinhaSelecionada) {
        val anterior = selecaoJob
        selecaoJob = viewModelScope.launch {
            anterior?.join()
            alternarLinhaSerial(linha)
        }
    }

    fun aplicarDeepLink(valor: String): Boolean {
        val linha = LinhaDeepLinkParser.parse(valor) ?: return false
        val anterior = selecaoJob
        selecaoJob = viewModelScope.launch {
            anterior?.join()
            if (_state.value.selecionadas.none { it.chaveId == linha.chaveId }) {
                alternarLinhaSerial(linha)
            }
            abrirGuiaLinha(linha)
        }
        return true
    }

    private suspend fun alternarLinhaSerial(linha: LinhaSelecionada) {
        val chave = linha.chaveId
        if (_state.value.selecionadas.none { it.chaveId == chave } &&
            _state.value.selecionadas.size >= LIMITE_LINHAS_ACOMPANHADAS
        ) {
            _state.update { it.copy(erro = MensagemUi.LimiteLinhas) }
            return
        }
        val adicionando = _state.value.selecionadas.none { it.chaveId == chave }
        val novasSnapshot = if (adicionando) _state.value.selecionadas + linha
        else _state.value.selecionadas.filterNot { it.chaveId == chave }
        publicarSelecao(novasSnapshot.toList())
        salvarFavoritosResiliente(novasSnapshot)
        if (adicionando) {
            lembrarFavorita(linha)
            solicitarAtualizacao()
        }
        carregarTracado()
    }

    private fun publicarSelecao(novas: List<LinhaSelecionada>): Boolean {
        if (_state.value.selecionadas == novas) return false
        _state.update { s ->
            val fontesSelecionadas = novas.map { linha ->
                when (linha) {
                    is LinhaSelecionada.Sppo -> Fonte.SPPO
                    is LinhaSelecionada.Brt -> Fonte.BRT
                    is LinhaSelecionada.Detro -> Fonte.DETRO
                }
            }.toSet()
            s.copy(
                selecionadas = novas,
                veiculos = LinhaSelecaoPolicy.podar(s.veiculos, novas),
                statusFontes = s.statusFontes.filterKeys { it in fontesSelecionadas },
                filtroLinhaId = s.filtroLinhaId?.takeIf { id -> novas.any { it.chaveId == id } }
            )
        }
        selectionGeneration++
        acordarPolling.tryEmit(Unit)
        return true
    }

    private suspend fun lembrarFavorita(linha: LinhaSelecionada) {
        val novas = (listOf(linha) + _state.value.favoritas.filterNot { it.chaveId == linha.chaveId })
            .take(MAX_FAVORITAS)
        _state.update { it.copy(favoritas = novas) }
        try {
            favoritosStore.salvarFavoritas(novas)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Histórico é conveniência; a seleção em si já foi salva.
        }
    }

    private suspend fun salvarFavoritosResiliente(snapshot: List<LinhaSelecionada>) {
        try {
            favoritosStore.salvar(snapshot)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // O comando seguinte da fila ainda precisa chegar ao armazenamento.
        }
    }

    /**
     * Só SPPO/BRT têm shape no GTFS; quando há até três linhas (ou sempre, no
     * modo extra "todas as linhas"), os traçados elegíveis são carregados juntos.
     * Acima disso, o chip/filtro seleciona explicitamente um único traçado.
     */
    private fun carregarTracado() {
        tracadoJob?.cancel()
        val snapshot = _state.value
        val linhasGtfs = linhasParaDesenhar(
            selecionadas = snapshot.selecionadas,
            filtroLinhaId = snapshot.filtroLinhaId,
            habilitado = snapshot.tracadosAtivos,
            todasAsLinhas = snapshot.tracadosTodasLinhas
        )
        val linhasDetro = linhasDetroParaDesenhar(
            selecionadas = snapshot.selecionadas,
            filtroLinhaId = snapshot.filtroLinhaId,
            habilitado = snapshot.tracadosAtivos,
            todasAsLinhas = snapshot.tracadosTodasLinhas
        )
        val linhasCatalogoDetro = LinhaSelecaoPolicy.resolverDetro(
            linhasDetro,
            snapshot.catalogoDetro
        )
        val chavesVisiveis = linhasGtfs.mapTo(HashSet()) { it.chaveId }
        val linhasProjecaoExtra = if (snapshot.projecaoTracado && snapshot.projecaoTracadoRemota) {
            snapshot.selecionadas.filter { it.codigoDoTracado() != null && it.chaveId !in chavesVisiveis }
        } else emptyList()
        _state.update { estado ->
            estado.copy(
                tracados = reterTracadosSolicitados(estado.tracados, linhasGtfs),
                tracadosSentido = estado.tracadosSentido.filterKeys { id -> linhasGtfs.any { it.chaveId == id } },
                tracadosProjecao = reterTracadosSolicitados(estado.tracadosProjecao, linhasProjecaoExtra),
                tracadosSentidoProjecao = estado.tracadosSentidoProjecao.filterKeys { id ->
                    linhasProjecaoExtra.any { it.chaveId == id }
                },
                tracadosDetro = reterTracadosDetroSolicitados(estado.tracadosDetro, linhasDetro)
            )
        }
        if (linhasGtfs.isEmpty() && linhasCatalogoDetro.isEmpty() && linhasProjecaoExtra.isEmpty()) {
            return
        }
        tracadoJob = viewModelScope.launch {
            val carregados = linhasGtfs.associate { linha ->
                linha.chaveId to gtfsRepo.tracadoDaRota(linha.codigoDoTracado()!!)
            }
            val sentidosCarregados = linhasGtfs.associate { linha ->
                linha.chaveId to gtfsRepo.tracadosPorSentido(linha.codigoDoTracado()!!)
            }.filterValues { it.isNotEmpty() }
            val projecaoCarregados = linhasProjecaoExtra.associate { linha ->
                linha.chaveId to gtfsRepo.tracadoDaRota(linha.codigoDoTracado()!!)
            }.filterValues { it.isNotEmpty() }
            val projecaoSentidos = linhasProjecaoExtra.associate { linha ->
                linha.chaveId to gtfsRepo.tracadosPorSentido(linha.codigoDoTracado()!!)
            }.filterValues { it.isNotEmpty() }
            val detroCarregados = agruparTracadosDetro(
                tracados = tracadoRepo.tracados(linhasCatalogoDetro),
                selecionadas = linhasDetro,
                catalogo = linhasCatalogoDetro
            )
            _state.update { estado ->
                if (linhasParaDesenhar(
                        estado.selecionadas,
                        estado.filtroLinhaId,
                        estado.tracadosAtivos,
                        estado.tracadosTodasLinhas
                    ).map(LinhaSelecionada::chaveId) == linhasGtfs.map(LinhaSelecionada::chaveId) &&
                    linhasDetroParaDesenhar(
                        estado.selecionadas,
                        estado.filtroLinhaId,
                        estado.tracadosAtivos,
                        estado.tracadosTodasLinhas
                    ).map(LinhaSelecionada::chaveId) == linhasDetro.map(LinhaSelecionada::chaveId)
                ) {
                    estado.copy(
                        tracados = carregados,
                        tracadosSentido = sentidosCarregados,
                        tracadosProjecao = projecaoCarregados,
                        tracadosSentidoProjecao = projecaoSentidos,
                        tracadosDetro = detroCarregados
                    )
                } else estado
            }
        }
    }

    fun abrirGuiaLinha(linha: LinhaSelecionada) = guiaLinha.abrirGuiaLinha(linha)

    fun fecharGuiaLinha() = guiaLinha.fecharGuiaLinha()

    fun carregarParadasDaLinha(veiculo: Veiculo) = guiaLinha.carregarParadas(veiculo.fonte, veiculo.linhaCodigo)

    /** Paradas das linhas acompanhadas, para o cartão "Próximo no seu ponto". */
    fun carregarParadasDasSelecionadas() = guiaLinha.carregarParadasDasSelecionadas()

    /** Linhas DETRO selecionadas — as que aceitam lugar marcado. */
    fun linhasDetroSelecionadas(): List<LinhaSelecionada.Detro> = avisosChegada.linhasDetroSelecionadas()

    fun marcarLocalDetro(linhaId: String, latitude: Double, longitude: Double) =
        avisosChegada.marcarLocalDetro(linhaId, latitude, longitude)

    fun removerAlerta(id: String) = avisosChegada.removerAlerta(id)

    fun alternarAlertaParada(parada: ParadaLinhaGtfs) = avisosChegada.alternarAlertaParada(parada)

    internal fun alertasParaSegundoPlano(): AlertasSegundoPlano? = avisosChegada.alertasParaSegundoPlano()

    fun consumirAlertaChegada() = avisosChegada.consumirAlertaChegada()

    /** A UI já exibiu o erro; não repetir na próxima recomposição. */
    fun consumirErro() {
        _state.update { it.copy(erro = null) }
    }

    // ---- polling ----

    fun iniciarPolling() {
        incorporarRetrato()
        if (pollingJob?.isActive == true) return
        pollingJob = viewModelScope.launch {
            var cicloDetro = 0L
            var cicloPrefeitura = 0L
            while (isActive) {
                val s = _state.value
                val intervalo = PollingPolicy.intervaloEfetivoMs(
                    minimoRemotoSegundos = s.intervaloMinimoRemotoSegundos,
                    redeMedida = s.redeMedida && s.economizarDadosMoveis
                )
                val intervaloDetro = PollingPolicy.intervaloDetroMs(intervalo)
                val agora = agoraMs()
                val ocioso = s.semConexao || s.selecionadas.isEmpty()
                val temDetro = !ocioso && s.selecionadas.any { it is LinhaSelecionada.Detro }
                val temPrefeitura = !ocioso && s.selecionadas.any { it !is LinhaSelecionada.Detro }
                var rodadaIgnorada = false

                if (!ocioso) {
                    val fazDetro = temDetro && agora - cicloDetro >= intervaloDetro
                    val fazPref = temPrefeitura && agora - cicloPrefeitura >= intervalo
                    if (fazDetro || fazPref) {
                        // Só avança o relógio do ciclo se a rodada REALMENTE
                        // começou. Antes, uma rodada anterior ainda em curso
                        // fazia atualizarAgora retornar sem rodar, mas o relógio
                        // avançava mesmo assim — a fonte perdia a vez.
                        val rodou = atualizarAgora(
                            incluirDetro = fazDetro, incluirPrefeitura = fazPref
                        )
                        if (rodou) {
                            if (fazDetro) cicloDetro = agora
                            if (fazPref) cicloPrefeitura = agora
                        } else {
                            rodadaIgnorada = true
                        }
                    }
                }

                // Dorme o que falta, não um tick fixo. Mudanças que alteram o
                // ritmo (seleção, rede, intervalo, config remota) acordam o
                // laço antes do prazo por acordarPolling.
                val espera = PollingPolicy.proximoDelayMs(
                    intervaloMs = intervalo,
                    temDetro = temDetro,
                    temPrefeitura = temPrefeitura,
                    ultimaDetroMs = cicloDetro,
                    ultimaPrefeituraMs = cicloPrefeitura,
                    agoraMs = agoraMs(),
                    ocioso = ocioso,
                    rodadaIgnorada = rodadaIgnorada,
                    intervaloDetroMs = intervaloDetro
                )
                withTimeoutOrNull(espera) { acordarPolling.first() }
            }
        }
        // Depois da atribuição, nunca dentro do launch: `viewModelScope` usa
        // Main.immediate e o corpo pode rodar antes de `pollingJob` receber o
        // valor — a guarda leria o job antigo e desistiria.
        // Reavalia o auto-sync: se a rede virou Wi-Fi com a tela apagada, o
        // coletor deixou passar de propósito.
        sincronizarEmWifi()
    }



    /**
     * Pede ao monitor uma releitura da rede.
     *
     * Chamado ao voltar ao primeiro plano: com a tela apagada o app podia perder
     * o callback de reconexão e ficar preso em "sem conexão" até ser
     * reiniciado. É barato e só pode corrigir para melhor.
     */
    fun revalidarRede() {
        networkMonitor.revalidar()
    }

    fun pararPolling() {
        pollingJob?.cancel()
        pollingJob = null
        salvarRetrato()
    }

    /**
     * Grava a frota da tela ao sair do mapa. O processo pode ser encerrado logo
     * depois; o `viewModelScope` segue vivo o bastante para uma escrita pequena.
     */
    private fun salvarRetrato() {
        val veiculos = _state.value.veiculos.values.toList()
        if (veiculos.isEmpty()) return
        val agora = agoraMs()
        viewModelScope.launch {
            try {
                retratoFrota.salvar(veiculos, agora)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Sem retrato, o mapa só abre vazio como antes.
            }
        }
    }

    /**
     * Ao voltar ao mapa com o processo vivo: o serviço de 3 min (ou o de avisos)
     * pode ter gravado posições mais novas que as da memória. Entram só as das
     * linhas selecionadas e só quando são mais novas.
     */
    private fun incorporarRetrato() {
        viewModelScope.launch {
            val retrato = try {
                retratoFrota.ler()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: return@launch
            val agora = agoraMs()
            _state.update { estado ->
                val candidatos = veiculosDoRetrato(retrato.veiculos, estado.selecionadas, agora)
                if (candidatos.isEmpty()) return@update estado
                val mesclados = mesclarRetrato(estado.veiculos.values, candidatos.values).associateBy { it.chave }
                if (mesclados == estado.veiculos) estado else estado.copy(veiculos = mesclados)
            }
        }
    }

    /**
     * Ao abrir sem nenhum ônibus na memória (processo novo), mostra o retrato
     * salvo das linhas selecionadas enquanto a primeira consulta chega. Se a
     * consulta já trouxe ônibus, o retrato não sobrescreve nada.
     */
    private suspend fun restaurarRetrato() {
        if (_state.value.veiculos.isNotEmpty()) return
        val retrato = try {
            retratoFrota.ler()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return
        val agora = agoraMs()
        _state.update { estado ->
            if (estado.veiculos.isNotEmpty()) return@update estado
            val restaurados = veiculosDoRetrato(retrato.veiculos, estado.selecionadas, agora)
            if (restaurados.isEmpty()) estado else estado.copy(veiculos = restaurados)
        }
    }

    /**
     * Janela SPPO adaptativa: cobre desde o último sucesso (+30 s de folga),
     * entre 60 s e 5 min — queda de rede não abre buraco nos dados.
     */
    private fun janelaSppoSegundos(): Long {
        if (ultimoSucessoSppoMs == 0L) return 60
        val gapSeg = (agoraMs() - ultimoSucessoSppoMs) / 1000 + 30
        return gapSeg.coerceIn(60, 300)
    }

    /**
     * Solicita uma atualização agora; se já há uma em andamento, acumula um único
     * pedido coalescido para rodar logo ao fim da rodada atual com a seleção mais recente.
     */
    private fun solicitarAtualizacao(incluirDetro: Boolean = true, incluirPrefeitura: Boolean = true) {
        if (atualizarAgora(incluirDetro, incluirPrefeitura)) return
        if (atualizacaoJob?.isActive == true) {
            if (incluirDetro) atualizacaoPendenteDetro = true
            if (incluirPrefeitura) atualizacaoPendentePrefeitura = true
        }
    }

    /**
     * Uma rodada de atualização; nunca roda em paralelo consigo mesma.
     * @return true se a rodada começou; false se foi ignorada (já havia uma
     *         em curso) — o polling usa isso para não pular a vez da fonte.
     */
    fun atualizarAgora(incluirDetro: Boolean = true, incluirPrefeitura: Boolean = true): Boolean {
        if (atualizacaoJob?.isActive == true) return false
        val roundGeneration = selectionGeneration
        val estadoRodada = _state.value
        val selecaoSolicitada = estadoRodada.selecionadas.filter { linha ->
            val fonte = when (linha) {
                is LinhaSelecionada.Detro -> Fonte.DETRO
                is LinhaSelecionada.Sppo -> Fonte.SPPO
                is LinhaSelecionada.Brt -> Fonte.BRT
            }
            fonte in estadoRodada.fontesHabilitadas && when (linha) {
                is LinhaSelecionada.Detro -> incluirDetro
                else -> incluirPrefeitura
            }
        }
        val detroConsultaveis = selecaoSolicitada.filterIsInstance<LinhaSelecionada.Detro>()
            .filter {
                LinhaSelecaoPolicy.resolverDetro(
                    listOf(it), estadoRodada.catalogoDetro
                ).isNotEmpty()
            }
            .map { it.chaveId }
            .toSet()
        val selecaoRodada = selecaoSolicitada.filter {
            it !is LinhaSelecionada.Detro || it.chaveId in detroConsultaveis
        }
        if (selecaoRodada.isEmpty()) return false
        val detroLinhasRodada = LinhaSelecaoPolicy.resolverDetro(
            selecaoRodada, estadoRodada.catalogoDetro
        )
        val job = viewModelScope.launch {
            val selecao = selecaoRodada
            _state.update { it.copy(atualizando = true, erro = null) }

            // Caminho preferencial: 1 request ao Worker (KBs, tudo filtrado no
            // servidor). Se falhar, cai para as APIs diretas na MESMA rodada.
            val resultados = fleetCollector.coletar(
                selecao,
                detroLinhasRodada,
                incluirDetro,
                incluirPrefeitura,
                janelaSppoSegundos()
            )

            val agora = agoraMs()
            fun reduzir(base: UiState, selecaoAtual: Boolean): FrotaReduction {
                val reducao = frotaReducer.aplicar(
                    state = base,
                    resultados = resultados,
                    selecaoDaRodadaAindaAtual = selecaoAtual,
                    agora = agora
                )
                // Registrar o mesmo ping duas vezes não muda nada (ver HistoricoPosicoes).
                val medias = historicoPosicoes.registrar(reducao.state.veiculos.values)
                return reducao.copy(
                    state = reducao.state.copy(velocidadesMedias = medias, rumosDerivados = historicoPosicoes.rumos)
                )
            }
            // Calcula fora da thread principal sobre um retrato do estado. Se
            // algo mudou nesse meio-tempo, refaz sobre o estado atual — raro,
            // e mantém a garantia de nunca perder uma escrita concorrente.
            val base = _state.value
            val selecaoAtualNaBase = roundGeneration == selectionGeneration
            val calculada = withContext(calculo) { reduzir(base, selecaoAtualNaBase) }
            var teveSucessoSppo = false
            _state.update { atual ->
                val selecaoAtual = roundGeneration == selectionGeneration
                val reducao = if (atual === base && selecaoAtual == selecaoAtualNaBase) {
                    calculada
                } else {
                    reduzir(atual, selecaoAtual)
                }
                teveSucessoSppo = reducao.teveSucessoSppo
                reducao.state
            }
            if (teveSucessoSppo) ultimoSucessoSppoMs = agora
            avisosChegada.avaliarAlertas()
            avisosChegada.conferirPrevisoes(agora)
        }
        atualizacaoJob = job
        job.invokeOnCompletion {
            _state.update { estado ->
                if (estado.atualizando) estado.copy(atualizando = false) else estado
            }
            if (atualizacaoJob === job) {
                atualizacaoJob = null
                val pendenteDetro = atualizacaoPendenteDetro
                val pendentePrefeitura = atualizacaoPendentePrefeitura
                if (pendenteDetro || pendentePrefeitura) {
                    atualizacaoPendenteDetro = false
                    atualizacaoPendentePrefeitura = false
                    viewModelScope.launch {
                        atualizarAgora(incluirDetro = pendenteDetro, incluirPrefeitura = pendentePrefeitura)
                    }
                }
            }
        }
        return true
    }

    override fun onCleared() {
        pararPolling()
        catalogoJob?.cancel()
        tracadoJob?.cancel()
        guiaLinha.cancelar()
        autoSyncRetryJob?.cancel()
        super.onCleared()
    }

    companion object {
        private const val INTERVALO_SERVICOS_SPPO_MS = 12 * 60 * 60 * 1_000L

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as RioBusApp
                MainViewModel(
                    veiculosRepo = app.veiculosRepository,
                    catalogoRepo = app.catalogoRepository,
                    gtfsRepo = app.gtfsRepository,
                    tracadoRepo = app.detroTracadoRepository,
                    favoritosStore = app.favoritosStore,
                    networkMonitor = app.networkMonitor,
                    nomeDeLugar = NomeDeLugarGeocoder(app),
                    registrarPrecisao = app.precisaoPrevisaoStore::adicionar,
                    retratoFrota = app.retratoFrotaStore
                )
            }
        }
    }
}
