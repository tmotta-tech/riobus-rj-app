package br.com.riobusrj.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import br.com.riobusrj.RioBusApp
import br.com.riobusrj.data.local.FavoritosStore
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.StatusFonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.model.FaixaHorarioGtfs
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.data.repository.FavoritosRepo
import br.com.riobusrj.data.repository.GtfsRepo
import br.com.riobusrj.data.repository.VeiculosRepo
import br.com.riobusrj.util.EstadoRede
import br.com.riobusrj.util.RedeMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class UiState(
    val selecaoCarregada: Boolean = false,
    val selecionadas: List<LinhaSelecionada> = emptyList(),
    val veiculos: Map<String, Veiculo> = emptyMap(),   // chave -> veículo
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
    /** Mostra o código da linha ao lado de cada ônibus no mapa. */
    val mostrarNomes: Boolean = false,
    val intervaloAtualizacaoSegundos: Int = 15,
    val gtfsMaxAgeDias: Long = 30,
    val filtroLinhaId: String? = null,
    /** Traçado da rota da 1ª linha selecionada (código → pontos), p/ polyline. */
    val tracado: List<Pair<Double, Double>> = emptyList(),
    val linhaGuiaId: String? = null,
    val linhaGuiaCodigo: String? = null,
    val linhaGuiaRotulo: String? = null,
    val paradasGuia: List<ParadaLinhaGtfs> = emptyList(),
    val frequenciasGuia: List<FaixaHorarioGtfs> = emptyList(),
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
    private val gtfsRepo: GtfsRepo,
    private val favoritosStore: FavoritosRepo,
    private val networkMonitor: RedeMonitor,
    // Relógio injetável: os testes controlam o tempo sem esperar de verdade.
    private val agoraMs: () -> Long = System::currentTimeMillis
) : ViewModel() {

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var pollingJob: Job? = null
    private var atualizacaoJob: Job? = null
    private var tracadoJob: Job? = null
    private var guiaJob: Job? = null
    private var autoSyncRetryJob: Job? = null
    private var selecaoJob: Job? = null
    private var autoSyncFeito = false
    private var alertasDentro = emptySet<String>()
    private var selectionGeneration = 0L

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
        agoraMs = agoraMs
    )
    private val frotaReducer = FrotaStateReducer(agoraMs)

    init {
        selecaoJob = viewModelScope.launch {
            // Migra favoritos antigos: dedupe por chaveId.
            val favs = favoritosStore.favoritos.first().distinctBy { it.chaveId }
            // Regrava o armazenamento real no formato ordenado; instalações
            // antigas usavam Set e perdiam qual linha controla o traçado.
            if (favoritosStore is FavoritosStore) {
                salvarFavoritosResiliente(favs)
            }
            publicarSelecao(favs)
            _state.update { it.copy(selecaoCarregada = true) }
            carregarTracado()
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
            favoritosStore.intervaloAtualizacaoSegundos.collect { v ->
                _state.update { it.copy(intervaloAtualizacaoSegundos = v.coerceIn(15, 60)) }
                acordarPolling.tryEmit(Unit)
            }
        }
        viewModelScope.launch {
            favoritosStore.mostrarNomes.collect { v ->
                _state.update { it.copy(mostrarNomes = v) }
            }
        }
        viewModelScope.launch {
            favoritosStore.alertas.collect { alertas ->
                alertasDentro = alertasDentro.intersect(alertas.map(AlertaParada::id).toSet())
                _state.update { it.copy(alertasParada = alertas) }
            }
        }
        viewModelScope.launch {
            var estavaSemConexao = false
            networkMonitor.estado.collect { rede: EstadoRede ->
                _state.update {
                    it.copy(redeMedida = rede.medida, semConexao = !rede.conectado)
                }
                acordarPolling.tryEmit(Unit)
                if (estavaSemConexao && rede.conectado) {
                    atualizarAgora() // reconectou → não espera o próximo ciclo
                }
                if (rede.conectado && !rede.medida) {
                    sincronizarEmWifi()
                }
                estavaSemConexao = !rede.conectado
            }
        }
        viewModelScope.launch {
            _state.update {
                it.copy(rotasGtfs = gtfsRepo.indiceLocal(), gtfsIdadeDias = gtfsRepo.idadeDias())
            }
        }
    }

    /**
     * Auto-sync em Wi-Fi (1x por sessão): baixa o GTFS se ausente ou vencido
     * (>30 dias, feed mensal). Em dados móveis nada disso roda — lá só as
     * posições GPS, que são leves.
     */
    private fun sincronizarEmWifi() {
        if (autoSyncFeito) return
        autoSyncFeito = true
        viewModelScope.launch {
            val idadeGtfs = gtfsRepo.idadeDias()
            if ((idadeGtfs == null || idadeGtfs > _state.value.gtfsMaxAgeDias) && !_state.value.baixandoGtfs) {
                baixarGtfs()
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
                val indice = gtfsRepo.baixarAtualizar()
                _state.update {
                    it.copy(
                        rotasGtfs = indice,
                        gtfsIdadeDias = 0,
                        baixandoGtfs = false,
                        avisoGtfs = MensagemUi.CatalogoAtualizado(indice.size)
                    )
                }
                enriquecerNomes()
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
            if (!rede.semConexao && !rede.redeMedida) {
                autoSyncFeito = false
                sincronizarEmWifi()
            }
        }
    }

    fun limparAvisoGtfs() {
        _state.update { it.copy(avisoGtfs = null, confirmarGtfsRedeMedida = false) }
    }

    /** Aplica nomes do GTFS aos veículos SPPO/BRT já no mapa. */
    private fun enriquecerNomes() {
        _state.update { s ->
            if (s.rotasGtfs.isEmpty()) return@update s
            s.copy(veiculos = s.veiculos.mapValues { (_, v) ->
                if (v.linhaNome == null) {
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

    fun alternarMostrarNomes() {
        val novo = !_state.value.mostrarNomes
        _state.update { it.copy(mostrarNomes = novo) }
        viewModelScope.launch { favoritosStore.salvarMostrarNomes(novo) }
    }

    fun definirFiltroLinha(linha: LinhaSelecionada?) {
        _state.update { estado ->
            estado.copy(filtroLinhaId = if (estado.filtroLinhaId == linha?.chaveId) null else linha?.chaveId)
        }
    }

    fun definirIntervaloAtualizacao(segundos: Int) {
        val novo = segundos.coerceIn(15, 60)
        _state.update { it.copy(intervaloAtualizacaoSegundos = novo) }
        acordarPolling.tryEmit(Unit)
        viewModelScope.launch { favoritosStore.salvarIntervaloAtualizacao(novo) }
    }

    /** Cicla auto → escuro → claro → auto. */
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
        if (adicionando) atualizarAgora()
        carregarTracado()
    }

    private fun publicarSelecao(novas: List<LinhaSelecionada>): Boolean {
        if (_state.value.selecionadas == novas) return false
        _state.update { s ->
            val fontesSelecionadas = novas.map { linha ->
                when (linha) {
                    is LinhaSelecionada.Sppo -> Fonte.SPPO
                    is LinhaSelecionada.Brt -> Fonte.BRT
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
     * Traçado da rota: mostra a linha da PRIMEIRA seleção com código (o mapa
     * desenha uma polyline). Nem toda linha tem shape publicado no GTFS; quando não tem, fica
     * traçado oficial, então fica sem — sem erro.
     */
    private fun carregarTracado() {
        tracadoJob?.cancel()
        val codigo = _state.value.selecionadas.firstNotNullOfOrNull {
            when (it) {
                is LinhaSelecionada.Sppo -> it.codigo
                is LinhaSelecionada.Brt -> it.codigo
            }
        }
        if (codigo == null) {
            _state.update { it.copy(tracado = emptyList()) }
            return
        }
        tracadoJob = viewModelScope.launch {
            _state.update { it.copy(tracado = gtfsRepo.tracadoDaRota(codigo)) }
        }
    }

    fun abrirGuiaLinha(linha: LinhaSelecionada) {
        val codigo = when (linha) {
            is LinhaSelecionada.Sppo -> linha.codigo
            is LinhaSelecionada.Brt -> linha.codigo
        }
        guiaJob?.cancel()
        if (codigo == null) {
            _state.update {
                it.copy(avisoGtfs = MensagemUi.GuiaIndisponivel)
            }
            return
        }
        guiaJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    linhaGuiaId = linha.chaveId,
                    linhaGuiaCodigo = codigo,
                    linhaGuiaRotulo = linha.rotulo,
                    paradasGuia = emptyList(),
                    frequenciasGuia = emptyList(),
                    carregandoGuia = true
                )
            }
            val paradas = async { gtfsRepo.paradasDaRota(codigo) }
            val frequencias = async { gtfsRepo.frequenciasDaRota(codigo) }
            val paradasCarregadas = paradas.await()
            val frequenciasCarregadas = frequencias.await()
            _state.update {
                it.copy(
                    paradasGuia = paradasCarregadas,
                    frequenciasGuia = frequenciasCarregadas,
                    carregandoGuia = false
                )
            }
        }
    }

    fun fecharGuiaLinha() {
        guiaJob?.cancel()
        guiaJob = null
        _state.update {
            it.copy(
                linhaGuiaId = null,
                linhaGuiaCodigo = null,
                linhaGuiaRotulo = null,
                paradasGuia = emptyList(),
                frequenciasGuia = emptyList(),
                carregandoGuia = false
            )
        }
    }

    fun alternarAlertaParada(parada: ParadaLinhaGtfs) {
        val linhaId = _state.value.linhaGuiaId ?: return
        val codigo = _state.value.linhaGuiaCodigo ?: return
        val novo = AlertaParada(
            linhaId = linhaId,
            linhaCodigo = codigo,
            stopId = parada.stopId,
            paradaNome = parada.nome,
            latitude = parada.latitude,
            longitude = parada.longitude
        )
        val atuais = _state.value.alertasParada
        val atualizados = if (atuais.any { it.id == novo.id }) {
            atuais.filterNot { it.id == novo.id }
        } else {
            atuais + novo
        }
        _state.update { it.copy(alertasParada = atualizados) }
        viewModelScope.launch { favoritosStore.salvarAlertas(atualizados) }
    }

    fun consumirAlertaChegada() {
        _state.update { it.copy(alertaChegadaMensagem = null) }
    }

    /** A UI já exibiu o erro; não repetir na próxima recomposição. */
    fun consumirErro() {
        _state.update { it.copy(erro = null) }
    }

    private fun avaliarAlertas() {
        val estado = _state.value
        val resultado = AlertaChegadaPolicy.avaliar(
            estado.alertasParada,
            estado.veiculos.values.toList(),
            alertasDentro
        )
        alertasDentro = resultado.dentro
        val primeiro = resultado.novos.firstOrNull() ?: return
        _state.update {
            it.copy(
                alertaChegadaMensagem = MensagemUi.OnibusChegando(
                    primeiro.linhaCodigo, primeiro.paradaNome
                )
            )
        }
    }

    // ---- polling ----

    fun iniciarPolling() {
        if (pollingJob?.isActive == true) return
        pollingJob = viewModelScope.launch {
            var cicloFrota = 0L
            while (isActive) {
                val s = _state.value
                val intervalo = PollingPolicy.intervaloEfetivoMs(
                    selecionadoSegundos = s.intervaloAtualizacaoSegundos,
                    redeMedida = s.redeMedida
                )
                val agora = agoraMs()
                val ocioso = s.semConexao || s.selecionadas.isEmpty()
                var rodadaIgnorada = false

                if (!ocioso) {
                    val vencido = agora - cicloFrota >= intervalo
                    if (vencido) {
                        // Só avança o relógio do ciclo se a rodada REALMENTE
                        // começou. Antes, uma rodada anterior ainda em curso
                        // fazia atualizarAgora retornar sem rodar, mas o relógio
                        // avançava mesmo assim — a fonte perdia a vez.
                        if (atualizarAgora()) cicloFrota = agora else rodadaIgnorada = true
                    }
                }

                // Dorme o que falta, não um tick fixo. Mudanças que alteram o
                // ritmo (seleção, rede, intervalo, config remota) acordam o
                // laço antes do prazo por acordarPolling.
                val espera = PollingPolicy.proximoDelayMs(
                    intervaloMs = intervalo,
                    ultimaRodadaMs = cicloFrota,
                    agoraMs = agoraMs(),
                    ocioso = ocioso,
                    rodadaIgnorada = rodadaIgnorada
                )
                withTimeoutOrNull(espera) { acordarPolling.first() }
            }
        }
    }



    fun pararPolling() {
        pollingJob?.cancel()
        pollingJob = null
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
     * Uma rodada de atualização; nunca roda em paralelo consigo mesma.
     * @return true se a rodada começou; false se foi ignorada (já havia uma
     *         em curso) — o polling usa isso para não avançar o relógio do ciclo.
     */
    fun atualizarAgora(): Boolean {
        if (atualizacaoJob?.isActive == true) return false
        val roundGeneration = selectionGeneration
        val selecaoRodada = _state.value.selecionadas
        if (selecaoRodada.isEmpty()) return false
        val job = viewModelScope.launch {
            _state.update { it.copy(atualizando = true, erro = null) }

            val resultados = fleetCollector.coletar(selecaoRodada, janelaSppoSegundos())

            val agora = agoraMs()
            var teveSucessoSppo = false
            _state.update { state ->
                val reducao = frotaReducer.aplicar(
                    state = state,
                    resultados = resultados,
                    selecaoDaRodadaAindaAtual = roundGeneration == selectionGeneration,
                    agora = agora
                )
                teveSucessoSppo = reducao.teveSucessoSppo
                reducao.state
            }
            if (teveSucessoSppo) ultimoSucessoSppoMs = agora
            avaliarAlertas()
        }
        atualizacaoJob = job
        job.invokeOnCompletion {
            _state.update { estado ->
                if (estado.atualizando) estado.copy(atualizando = false) else estado
            }
            if (atualizacaoJob === job) atualizacaoJob = null
        }
        return true
    }

    override fun onCleared() {
        pararPolling()
        tracadoJob?.cancel()
        guiaJob?.cancel()
        autoSyncRetryJob?.cancel()
        super.onCleared()
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as RioBusApp
                MainViewModel(
                    veiculosRepo = app.veiculosRepository,
                    gtfsRepo = app.gtfsRepository,
                    favoritosStore = app.favoritosStore,
                    networkMonitor = app.networkMonitor
                )
            }
        }
    }
}
