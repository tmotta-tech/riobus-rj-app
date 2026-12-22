package br.com.riobusrj.ui

import br.com.riobusrj.alerta.AlertasSegundoPlano
import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.data.model.LinhaDetro
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import br.com.riobusrj.data.repository.FavoritosRepo
import br.com.riobusrj.data.repository.TracadoRepo
import br.com.riobusrj.util.NomeDeLugar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Avisos de chegada: lugares marcados, fila de mensagens e conferência das previsões. */
internal class MainViewModelAvisos(
    private val state: MutableStateFlow<UiState>,
    private val escopo: CoroutineScope,
    private val favoritosStore: FavoritosRepo,
    private val tracadoRepo: TracadoRepo,
    private val nomeDeLugar: NomeDeLugar,
    private val registrarPrecisao: suspend (List<RegistroPrevisao>) -> Unit,
    private val calculo: CoroutineDispatcher,
    private val agoraMs: () -> Long
) {
    private var alertasDentro = emptySet<String>()
    private var alertasVistoDentroEmMs = emptyMap<String, Long>()
    private val filaAlertasChegada = AlertaChegadaFila()
    private val avaliadorPrevisoes = AvaliadorPrevisoes()

    fun aoCarregarAlertas(alertas: List<AlertaParada>) {
        alertasDentro = alertasDentro.intersect(alertas.map(AlertaParada::id).toSet())
        state.update { it.copy(alertasParada = alertas) }
        carregarTracadosAlertasDetro(alertas)
    }

    /** Linhas DETRO selecionadas — as que aceitam lugar marcado. */
    fun linhasDetroSelecionadas(): List<LinhaSelecionada.Detro> =
        state.value.selecionadas.filterIsInstance<LinhaSelecionada.Detro>()

    /**
     * Aviso de chegada num lugar marcado (DETRO). As linhas internas vêm do
     * catálogo agora, para o aviso com o app fechado consultar sem depender da
     * seleção; o nome da rua vem do aparelho e pode faltar.
     */
    fun marcarLocalDetro(linhaId: String, latitude: Double, longitude: Double) {
        val linha = linhasDetroSelecionadas().firstOrNull { it.chaveId == linhaId } ?: return
        val internas = LinhaSelecaoPolicy.resolverDetro(listOf(linha), state.value.catalogoDetro)
            .map { "${it.idEmpresa}:${it.idInterno}:${it.codigoComercial}" }
        escopo.launch {
            val nome = try {
                nomeDeLugar.nome(latitude, longitude)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val novo = AlertaParada(
                linhaId = linha.chaveId,
                linhaCodigo = linha.codigo,
                stopId = AlertaParada.PREFIXO_LOCAL +
                    String.format(java.util.Locale.ROOT, "%.5f,%.5f", latitude, longitude),
                paradaNome = nome.orEmpty(),
                latitude = latitude,
                longitude = longitude,
                detroLinhas = internas
            )
            val atualizados = state.value.alertasParada.filterNot { it.id == novo.id } + novo
            filaAlertasChegada.reter(atualizados.mapTo(HashSet()) { it.id })
            state.update { it.copy(alertasParada = atualizados, alertaChegadaMensagem = filaAlertasChegada.atual()) }
            carregarTracadosAlertasDetro(atualizados)
            favoritosStore.salvarAlertas(atualizados)
        }
    }

    fun removerAlerta(id: String) {
        val atualizados = state.value.alertasParada.filterNot { it.id == id }
        filaAlertasChegada.reter(atualizados.mapTo(HashSet()) { it.id })
        state.update { it.copy(alertasParada = atualizados, alertaChegadaMensagem = filaAlertasChegada.atual()) }
        carregarTracadosAlertasDetro(atualizados)
        escopo.launch { favoritosStore.salvarAlertas(atualizados) }
    }

    /**
     * Traçados das linhas DETRO com lugar marcado, pela chave da linha. Carregados
     * à parte dos traçados do mapa, que dependem da seleção e da opção de exibir.
     */
    private fun carregarTracadosAlertasDetro(alertas: List<AlertaParada>) {
        val porLinha = alertas.filter { it.localMarcado && it.detroLinhas.isNotEmpty() }
            .groupBy { it.linhaId }
            .mapValues { (_, lista) -> lista.flatMap { it.detroLinhas }.distinct() }
        state.update { estado ->
            estado.copy(tracadosAlertasDetro = estado.tracadosAlertasDetro.filterKeys { it in porLinha })
        }
        val faltando = porLinha.filterKeys { it !in state.value.tracadosAlertasDetro }
        if (faltando.isEmpty()) return
        escopo.launch {
            val carregados = faltando.mapValues { (_, internas) ->
                val linhas = internas.mapNotNull(::linhaDetroDoAlerta)
                try {
                    tracadoRepo.tracados(linhas).flatMap { it.segmentos }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            }.filterValues { it.isNotEmpty() }
            state.update { it.copy(tracadosAlertasDetro = it.tracadosAlertasDetro + carregados) }
        }
    }

    fun alternarAlertaParada(parada: ParadaLinhaGtfs) {
        val linhaId = state.value.linhaGuiaId ?: return
        val codigo = state.value.linhaGuiaCodigo ?: return
        val novo = AlertaParada(
            linhaId = linhaId,
            linhaCodigo = codigo,
            stopId = parada.stopId,
            paradaNome = parada.nome,
            latitude = parada.latitude,
            longitude = parada.longitude
        )
        val atuais = state.value.alertasParada
        val atualizados = if (atuais.any { it.id == novo.id }) {
            atuais.filterNot { it.id == novo.id }
        } else {
            atuais + novo
        }
        filaAlertasChegada.reter(atualizados.mapTo(HashSet()) { it.id })
        state.update {
            it.copy(alertasParada = atualizados, alertaChegadaMensagem = filaAlertasChegada.atual())
        }
        escopo.launch { favoritosStore.salvarAlertas(atualizados) }
    }

    /**
     * O que o serviço de segundo plano herda ao fechar o app: os alertas ligados,
     * quais ônibus já estavam na parada (para não repetir o aviso) e o intervalo.
     * Nulo quando a opção está desligada ou não há alerta — aí nada deve rodar.
     */
    fun alertasParaSegundoPlano(): AlertasSegundoPlano? {
        val estado = state.value
        if (!estado.avisosSegundoPlano || estado.alertasParada.isEmpty()) return null
        val intervalo = PollingPolicy.intervaloEfetivoMs(
            minimoRemotoSegundos = estado.intervaloMinimoRemotoSegundos,
            redeMedida = estado.redeMedida && estado.economizarDadosMoveis
        )
        return AlertasSegundoPlano(
            dentro = alertasDentro,
            intervaloSegundos = (intervalo / 1_000L).toInt()
        )
    }

    fun consumirAlertaChegada() {
        filaAlertasChegada.consumir()
        state.update { it.copy(alertaChegadaMensagem = filaAlertasChegada.atual()) }
    }

    /** Projeta os ônibus nos percursos dos alertas fora da thread principal. */
    suspend fun avaliarAlertas() {
        val estado = state.value
        if (estado.alertasParada.isEmpty()) {
            alertasDentro = emptySet()
            alertasVistoDentroEmMs = emptyMap()
            return
        }
        val dentroAnterior = alertasDentro
        val vistoAnterior = alertasVistoDentroEmMs
        val agora = agoraMs()
        val resultado = withContext(calculo) {
            AlertaChegadaPolicy.avaliar(
                estado.alertasParada,
                estado.veiculos.values.toList(),
                dentroAnterior,
                agoraMs = agora,
                statusFontes = estado.statusFontes,
                paradasPorLinha = estado.paradasChegada,
                velocidadesMedias = estado.velocidadesMedias,
                rumos = estado.rumosDerivados,
                tracadosDetro = estado.tracadosDetro + estado.tracadosAlertasDetro,
                vistoDentroEmMsAnterior = vistoAnterior
            )
        }
        // Um alerta removido durante o cálculo não pode voltar por aqui.
        val idsAtuais = state.value.alertasParada.mapTo(HashSet()) { it.id }
        alertasDentro = resultado.dentro.intersect(idsAtuais)
        alertasVistoDentroEmMs = resultado.vistoDentroEmMs.filterKeys { it in idsAtuais }
        val novos = resultado.novos.filter { it.id in idsAtuais }
        if (novos.isEmpty()) return
        filaAlertasChegada.adicionar(
            novos.map {
                MensagemUi.OnibusChegando(
                    it.linhaCodigo, it.paradaNome, alertaId = it.id, minutos = resultado.minutos[it.id]
                )
            }
        )
        state.update {
            it.copy(
                alertaChegadaMensagem = filaAlertasChegada.atual()
            )
        }
    }

    /**
     * Confere previsões anteriores com as posições novas e guarda as que
     * fecharam. Fora da thread principal, como [avaliarAlertas]; as rodadas
     * não se sobrepõem, então o avaliador nunca é usado por duas ao mesmo tempo.
     */
    suspend fun conferirPrevisoes(agora: Long) {
        val estado = state.value
        val conferidas = withContext(calculo) {
            avaliadorPrevisoes.observar(
                estado.veiculos.values, estado.paradasChegada, estado.velocidadesMedias, estado.rumosDerivados, agora
            )
        }
        if (conferidas.isEmpty()) return
        escopo.launch {
            try {
                registrarPrecisao(conferidas)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Medição é diagnóstico: falha ao gravar não atrapalha o mapa.
            }
        }
    }
}

/** "empresa:idInterno:código" (guardado no aviso) de volta a uma LinhaDetro consultável. */
internal fun linhaDetroDoAlerta(texto: String): LinhaDetro? {
    val partes = texto.split(":", limit = 3)
    if (partes.size < 3) return null
    val empresa = partes[0].toIntOrNull() ?: return null
    val interno = partes[1].toLongOrNull() ?: return null
    return LinhaDetro(
        idInterno = interno, idEmpresa = empresa, codigoComercial = partes[2],
        descricao = partes[2], cnpjOperadora = ""
    )
}
