package br.com.riobusrj.update

import android.app.Application
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.work.WorkInfo
import br.com.riobusrj.BuildConfig
import br.com.riobusrj.R
import br.com.riobusrj.RioBusApp
import br.com.riobusrj.data.local.AtualizacaoStore
import br.com.riobusrj.data.repository.AtualizacaoRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/** O que a UI mostra: cartão inicial de confirmação de download forçado por dados móveis. */
data class ConfirmacaoDownload(val versionCode: Int, val versionName: String, val tamanhoBytes: Long)

data class AtualizacaoUiState(
    val habilitado: Boolean = false,
    val versionNameInstalada: String = "",
    val ultimaVerificacaoMs: Long? = null,
    val estado: AtualizacaoEstado = AtualizacaoEstado.Ocioso,
    val bannerDispensadoParaVersao: Int? = null,
    val confirmacaoDownload: ConfirmacaoDownload? = null,
    val verificandoAgora: Boolean = false,
    val mensagemAcao: String? = null,
    /** A tela de configurações de "fontes desconhecidas" precisa ser aberta antes de instalar. */
    val pedirPermissaoInstalacao: Boolean = false,
    /** A atualização automática falhou: oferecer o download pelo navegador. */
    val instalacaoFalhou: Boolean = false
) {
    val mostrarBanner: Boolean get() {
        val pronta = estado as? AtualizacaoEstado.Pronta ?: return false
        return pronta.versionCode != bannerDispensadoParaVersao
    }
}

internal data class AcoesAtualizacao(
    val bannerDispensado: Int?,
    val confirmacao: ConfirmacaoDownload?,
    val verificando: Boolean,
    val pedirPermissao: Boolean,
    val mensagem: String?
)

internal fun observarAcoesAtualizacao(
    bannerDispensado: StateFlow<Int?>,
    confirmacao: StateFlow<ConfirmacaoDownload?>,
    verificando: StateFlow<Boolean>,
    pedirPermissao: StateFlow<Boolean>,
    mensagem: StateFlow<String?>
): Flow<AcoesAtualizacao> = combine(
    bannerDispensado, confirmacao, verificando, pedirPermissao, mensagem
) { banner, download, verificacao, permissao, aviso ->
    AcoesAtualizacao(banner, download, verificacao, permissao, aviso)
}

/**
 * Orquestra a autoatualização para a UI: combina o que está persistido
 * ([AtualizacaoStore]) com o que o WorkManager sabe sobre o download em curso,
 * e expõe as ações que o cartão do mapa e a seção de Opções disparam.
 *
 * Fica fora do [br.com.riobusrj.ui.MainViewModel] de propósito — é um recurso
 * independente da frota/seleção de linhas, com seu próprio ciclo de vida.
 */
class AtualizacaoViewModel(private val app: Application) : ViewModel() {

    private val store: AtualizacaoStore get() = (app as RioBusApp).atualizacaoStore
    private val repo: AtualizacaoRepository get() = (app as RioBusApp).atualizacaoRepository

    private val _bannerDispensadoParaVersao = MutableStateFlow<Int?>(null)
    private val _confirmacaoDownload = MutableStateFlow<ConfirmacaoDownload?>(null)
    private val _verificandoAgora = MutableStateFlow(false)
    private val _pedirPermissaoInstalacao = MutableStateFlow(false)
    private val _mensagemAcao = MutableStateFlow<String?>(null)

    private val acoesUi = observarAcoesAtualizacao(
        _bannerDispensadoParaVersao,
        _confirmacaoDownload,
        _verificandoAgora,
        _pedirPermissaoInstalacao,
        _mensagemAcao
    )

    val state: StateFlow<AtualizacaoUiState> = combine(
        store.ultimaVerificacaoMs,
        store.pronta,
        AtualizacaoScheduler.progressoDownload(app),
        store.falhaInstalacao,
        acoesUi
    ) { ultimaVerificacao, pronta, workInfos, falhaInstalacao, acoes ->
        AtualizacaoUiState(
            habilitado = BuildConfig.AUTO_UPDATE_ENABLED,
            versionNameInstalada = versionNameInstalada(),
            ultimaVerificacaoMs = ultimaVerificacao,
            estado = pronta ?: derivarEstadoDeWorkInfos(workInfos),
            bannerDispensadoParaVersao = acoes.bannerDispensado,
            confirmacaoDownload = acoes.confirmacao,
            verificandoAgora = acoes.verificando,
            mensagemAcao = acoes.mensagem,
            pedirPermissaoInstalacao = acoes.pedirPermissao,
            instalacaoFalhou = falhaInstalacao
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AtualizacaoUiState())

    private fun derivarEstadoDeWorkInfos(infos: List<WorkInfo>): AtualizacaoEstado =
        derivarEstadoDownload(infos)

    private fun versionNameInstalada(): String = try {
        app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
    } catch (_: Exception) {
        ""
    }

    private fun versionCodeInstalado(): Int {
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        return PackageInfoCompat.getLongVersionCode(info).toInt()
    }

    /**
     * Botão "Verificar agora" nas Opções. O `WorkManager` não devolve o
     * resultado da checagem diretamente — o spinner só dura o suficiente para
     * dar feedback de que o toque funcionou; `ultimaVerificacaoMs` (persistida
     * pelo próprio worker) é a fonte da verdade sobre quando terminou.
     */
    fun verificarAgora() {
        _verificandoAgora.value = true
        AtualizacaoScheduler.verificarAgora(app)
        viewModelScope.launch {
            delay(1_500)
            _verificandoAgora.value = false
        }
    }

    /**
     * "Baixar e instalar agora (usa dados móveis)": busca o manifesto na hora
     * para poder mostrar o tamanho ANTES de gastar dados — só enfileira o
     * download depois da confirmação do usuário em [confirmarDownloadForcado].
     */
    fun prepararDownloadForcado() {
        viewModelScope.launch {
            val manifesto = try {
                repo.buscarManifesto()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _mensagemAcao.value = app.getString(R.string.atualizacao_consulta_falhou)
                return@launch
            }
            if (manifesto == null) {
                _mensagemAcao.value = app.getString(R.string.atualizacao_sem_versao)
                return@launch
            }
            if (!AtualizacaoPolicy.ehCandidata(manifesto, versionCodeInstalado(), Build.VERSION.SDK_INT)) {
                _mensagemAcao.value = app.getString(R.string.atualizacao_sem_candidata)
                return@launch
            }
            _confirmacaoDownload.value = ConfirmacaoDownload(
                versionCode = manifesto.versionCode,
                versionName = manifesto.versionName,
                tamanhoBytes = manifesto.size
            )
        }
    }

    fun cancelarConfirmacaoDownload() {
        _confirmacaoDownload.value = null
    }

    fun confirmarDownloadForcado() {
        val confirmacao = _confirmacaoDownload.value ?: return
        _confirmacaoDownload.value = null
        AtualizacaoScheduler.baixar(app, confirmacao.versionCode, forcadoPeloUsuario = true)
    }

    /** O cartão "Nova atualização" some até a próxima versão ficar pronta. */
    fun dispensarBanner(versionCode: Int) {
        _bannerDispensadoParaVersao.value = versionCode
    }

    /**
     * @return true se a instalação foi iniciada; false se a UI precisa antes
     * abrir a tela de "permitir instalar apps desconhecidos" (o estado
     * [AtualizacaoUiState.pedirPermissaoInstalacao] sobe para true nesse caso).
     */
    fun instalar(): Boolean {
        val pronta = state.value.estado as? AtualizacaoEstado.Pronta ?: run {
            _mensagemAcao.value = app.getString(R.string.atualizacao_notif_indisponivel)
            return false
        }
        if (!AtualizacaoInstalador.podeInstalarDeFontesDesconhecidas(app)) {
            _pedirPermissaoInstalacao.value = true
            return false
        }
        return try {
            val respostasAntes = AtualizacaoInstalador.respostasDoSistema
            AtualizacaoInstalador.instalar(app, File(pronta.caminhoArquivo))
            vigiarSilencioDoSistema(respostasAntes)
            true
        } catch (_: Exception) {
            registrarFalhaInstalacao()
            false
        }
    }

    /**
     * "Toquei em instalar e nada aconteceu": se o sistema não devolver nem a
     * tela de confirmação nem um erro, o toque não pode terminar em silêncio.
     * A resposta normal chega em um ou dois segundos.
     */
    private fun vigiarSilencioDoSistema(respostasAntes: Int) {
        viewModelScope.launch {
            delay(ESPERA_RESPOSTA_INSTALADOR_MS)
            if (AtualizacaoInstalador.respostasDoSistema == respostasAntes) {
                store.marcarFalhaInstalacao()
            }
        }
    }

    /** Sobe o aviso que oferece o download pelo navegador. */
    fun registrarFalhaInstalacao() {
        viewModelScope.launch { store.marcarFalhaInstalacao() }
    }

    fun falhaInstalacaoTratada() {
        viewModelScope.launch { store.limparFalhaInstalacao() }
    }

    /** O navegador não abriu: sem ele não há caminho alternativo a oferecer. */
    fun navegadorIndisponivel() {
        _mensagemAcao.value = app.getString(R.string.atualizacao_navegador_indisponivel)
    }

    fun mensagemAcaoMostrada() {
        _mensagemAcao.value = null
    }

    /** Chamado quando a UI já abriu a tela de permissão e voltou a exibir o app. */
    fun permissaoInstalacaoTratada() {
        _pedirPermissaoInstalacao.value = false
    }

    companion object {
        private const val ESPERA_RESPOSTA_INSTALADOR_MS = 10_000L

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as Application
                AtualizacaoViewModel(app)
            }
        }
    }
}

internal fun derivarEstadoDownload(infos: List<WorkInfo>): AtualizacaoEstado {
    val rodando = infos.firstOrNull { it.state == WorkInfo.State.RUNNING }
    if (rodando != null) {
        val progresso = rodando.progress.getInt(AtualizacaoDownloadWorker.CHAVE_PROGRESSO, 0)
        val versionCode = rodando.progress.getInt(AtualizacaoDownloadWorker.CHAVE_VERSION_CODE_PROGRESSO, 0)
        return AtualizacaoEstado.Baixando(versionCode, progresso)
    }
    val naFila = infos.firstOrNull { it.state == WorkInfo.State.ENQUEUED }
    if (naFila != null) {
        val versionCode = naFila.progress.getInt(AtualizacaoDownloadWorker.CHAVE_VERSION_CODE_PROGRESSO, 0)
        return AtualizacaoEstado.AguardandoRede(versionCode)
    }
    val falhou = infos.firstOrNull { it.state == WorkInfo.State.FAILED }
    if (falhou != null) {
        val mensagem = falhou.outputData.getString(AtualizacaoDownloadWorker.CHAVE_ERRO)
        return AtualizacaoEstado.Erro(mensagem ?: "Falha ao baixar a atualização")
    }
    return AtualizacaoEstado.Ocioso
}
