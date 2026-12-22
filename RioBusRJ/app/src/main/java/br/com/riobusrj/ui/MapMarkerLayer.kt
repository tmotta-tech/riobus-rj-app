package br.com.riobusrj.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.android.gms.maps.model.LatLngBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.CameraPositionState
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.currentCameraPositionState
import com.google.maps.android.compose.rememberUpdatedMarkerState
import br.com.riobusrj.data.model.Fonte
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.ui.theme.LocalReducedMotion
import br.com.riobusrj.util.CoresLinha
import br.com.riobusrj.util.GeoUtils
import br.com.riobusrj.util.MarkerIcons

/** A partir deste zoom a gota volta ao tamanho cheio, com miolo. */
internal const val ZOOM_GOTA_CHEIA = 14f

private const val DURACAO_GIRO_MS = 300

/**
 * Teto do deslize até o ponto do traçado quando o ônibus anda sobre ele: ali o
 * marcador já está em movimento, e o deslize só corrige o desvio do ping novo.
 */
private const val MAXIMO_ALCANCE_TRACADO_MS = 5_000L

/** Passo da projeção e do deslize: ~10 quadros/s bastam a 30 km/h (menos de 1 m por passo). */
private const val PASSO_PROJECAO_MS = 100L

/** Abaixo disso a seta não gira: só a troca de trecho do traçado mexe nela, não cada passo. */
private const val GIRO_MINIMO_GRAUS = 3f

/**
 * Acima disso os ônibus pulam para a posição nova em vez de deslizar: com o
 * BRT inteiro no mapa, animar centenas de marcadores ao mesmo tempo custa
 * mais quadros do que o deslize vale.
 */
private const val MAX_MARCADORES_ANIMADOS = 150

/**
 * @param zoomProximo zoom ≥ 14: gota de 18 dp com miolo; abaixo, 13 dp sem miolo.
 * @param rumoCamera a gota não é `flat` (não achata com a inclinação), então
 *   a rotação é relativa à tela e precisa descontar o giro do mapa.
 */
@Composable
internal fun MapMarkerLayer(
    state: MapaState,
    animacoesAtivas: Boolean,
    escuro: Boolean = false,
    selecionadoChave: String? = null,
    zoomProximo: Boolean = true,
    rumoCamera: Float = 0f,
    onMarkerClick: (String) -> Unit
) {
    val agoraMs = System.currentTimeMillis()
    val reduzMovimento = LocalReducedMotion.current
    val densidade = LocalDensity.current.density
    val cacheGotas = remember { HashMap<ChaveIcone, BitmapDescriptor>() }
    val camera = currentCameraPositionState
    val regiao = remember(camera) { RegiaoVisivel(camera) }

    val marcadores = selecionarMarcadores(state.veiculos.values, state.ocultarInativos, agoraMs)
    val animar = animacoesAtivas && !reduzMovimento && marcadores.size <= MAX_MARCADORES_ANIMADOS
    val projetar = animar && state.projecaoTracado && !state.semConexao
    val trilhos = remember(
        state.tracados, state.tracadosSentido, state.tracadosDetro,
        state.tracadosProjecao, state.tracadosSentidoProjecao
    ) {
        trilhosPorLinha(
            state.tracadosProjecao + state.tracados,
            state.tracadosDetro,
            state.tracadosSentidoProjecao + state.tracadosSentido
        )
    }
    marcadores.forEach { veiculo ->
        key(veiculo.chave) {
            val indice = indiceDaLinha(state.selecionadas, veiculo)
            val cor = corDoVeiculo(veiculo, indice, escuro)
            val selecionado = selecionadoChave == veiculo.chave
            val tamanho = when {
                selecionado -> MarkerIcons.Tamanho.SELECIONADA
                zoomProximo -> MarkerIcons.Tamanho.CHEIA
                else -> MarkerIcons.Tamanho.AFASTADA
            }
            val congelado = state.semConexao

            val icone = cacheGotas.getOrPut(ChaveIcone(cor, escuro, tamanho, congelado, densidade)) {
                MarkerIcons.gota(
                    corArgb = cor,
                    density = densidade,
                    escuro = escuro,
                    tamanho = tamanho,
                    congelado = congelado
                )
            }

            MarcadorVeiculo(
                veiculo = veiculo,
                icone = icone,
                alpha = alphaMarcador(veiculo, agoraMs),
                zIndex = if (selecionado) 2f else 1f,
                rumoCamera = rumoCamera,
                animar = animar,
                projecao = if (projetar) {
                    ProjecaoMarcador(
                        trilhos = state.selecionadas.getOrNull(indice)?.let { trilhos[it.chaveId] }.orEmpty(),
                        velocidadeMediaKmh = state.velocidadesMedias[veiculo.chave],
                        rumoGraus = state.rumosDerivados[veiculo.chave] ?: veiculo.direcaoGraus
                    )
                } else null,
                regiao = regiao,
                onClick = onMarkerClick
            )
        }
    }

    // Filtro por linha (3a): as outras linhas continuam no mapa, a 25% e sem
    // toque, para dar contexto sem competir com a linha escolhida.
    selecionarMarcadores(state.veiculosEsmaecidos.values, state.ocultarInativos, agoraMs).forEach { veiculo ->
        key("esmaecido-${veiculo.chave}") {
            val cor = corDoVeiculo(veiculo, indiceDaLinha(state.selecionadas, veiculo), escuro)
            val tamanho = if (zoomProximo) MarkerIcons.Tamanho.CHEIA else MarkerIcons.Tamanho.AFASTADA
            val icone = cacheGotas.getOrPut(ChaveIcone(cor, escuro, tamanho, state.semConexao, densidade)) {
                MarkerIcons.gota(cor, densidade, escuro, tamanho, state.semConexao)
            }
            Marker(
                state = rememberUpdatedMarkerState(position = LatLng(veiculo.latitude, veiculo.longitude)),
                icon = icone,
                anchor = Offset(.5f, .5f),
                alpha = .25f * alphaMarcador(veiculo, agoraMs),
                rotation = (veiculo.direcaoGraus ?: 0f) - rumoCamera,
                flat = false,
                zIndex = 0f,
                onClick = { true }
            )
        }
    }
}

/** O que o marcador precisa para andar sobre o traçado; null desliga. */
@Immutable
private data class ProjecaoMarcador(
    val trilhos: List<Trilho>,
    val velocidadeMediaKmh: Double?,
    val rumoGraus: Float?
)

/**
 * Última âncora do marcador, para o ping seguinte não puxá-lo para trás
 * ([semRecuo]), e o último rumo desenhado, para a seta girar pelo lado curto.
 */
private class MemoriaProjecao(criadoEmMs: Long) {
    var ancora: Ancora? = null
    var rumoDesenhado: Float? = null

    /** Quando chegou a posição anterior: mede quanto o próximo deslize deve durar. */
    var ultimaMudancaMs: Long = criadoEmMs
    var mudouAlgumaVez = false
}

/**
 * Um ônibus. Função própria de propósito: é o escopo de recomposição dele.
 *
 * O deslize entre pings escreve só em [MarkerState.position], fora da
 * composição. Antes a posição animada era lida no corpo da camada, e cada
 * quadro dos 1,2 s de animação recompunha a camada inteira — todos os
 * marcadores, a cada rodada de polling.
 *
 * Com [projecao], depois do deslize ele segue andando pelo traçado
 * (`ProjecaoTracado.kt`) até a janela acabar; sem posição nova por
 * [PROJECAO_RETORNO_MS], volta para onde o GPS disse. Enquanto anda, a seta
 * aponta para o trecho do traçado, e não para o rumo do último sinal. Ela só
 * muda quando o trecho vira mais que [GIRO_MINIMO_GRAUS], então o marcador
 * recompõe nas curvas, não a cada passo.
 */
@Composable
private fun MarcadorVeiculo(
    veiculo: Veiculo,
    icone: BitmapDescriptor,
    alpha: Float,
    zIndex: Float,
    rumoCamera: Float,
    animar: Boolean,
    projecao: ProjecaoMarcador?,
    regiao: RegiaoVisivel,
    onClick: (String) -> Unit
) {
    val alvo = LatLng(veiculo.latitude, veiculo.longitude)
    val estado = remember { MarkerState(alvo) }
    val memoria = remember { MemoriaProjecao(System.currentTimeMillis()) }
    val animarAtual by rememberUpdatedState(animar)
    val projecaoAtual by rememberUpdatedState(projecao)
    val veiculoAtual by rememberUpdatedState(veiculo)
    val rumoTracado = remember { mutableStateOf<Float?>(null) }
    val ciclo = LocalLifecycleOwner.current.lifecycle

    val temProjecao = projecao != null && projecao.trilhos.isNotEmpty()

    LaunchedEffect(alvo, temProjecao) {
        val inicio = estado.position
        val agora = System.currentTimeMillis()
        val duracao = DeslizePolicy.duracaoMs(
            fonte = veiculoAtual.fonte,
            desdeUltimaMudancaMs = if (memoria.mudouAlgumaVez) agora - memoria.ultimaMudancaMs else null,
            distanciaMetros = GeoUtils.distanciaMetros(inicio.latitude, inicio.longitude, alvo.latitude, alvo.longitude)
        )
        if (inicio != alvo) {
            memoria.mudouAlgumaVez = true
            memoria.ultimaMudancaMs = agora
        }
        val ancora = projecaoAtual?.let { p ->
            ancorar(veiculoAtual, p.trilhos, p.velocidadeMediaKmh, p.rumoGraus, agora)
        }?.let { semRecuo(memoria.ancora, it, agora) }
        memoria.ancora = ancora
        if (ancora == null) {
            rumoTracado.value = null
            deslizar(estado, inicio, alvo, animarAtual, regiao, ciclo, duracao)
            return@LaunchedEffect
        }
        // Desliza de onde está até o ponto do traçado que anda, e segue nele.
        val alcance = duracao.coerceIn(DeslizePolicy.MINIMO_MS, MAXIMO_ALCANCE_TRACADO_MS)
        while (true) {
            ciclo.esperarTelaVisivel()
            val instante = System.currentTimeMillis()
            if (projecaoAtual == null || instante - ancora.instanteMs >= PROJECAO_RETORNO_MS) break
            val f = ((instante - agora).toFloat() / alcance).coerceAtMost(1f)
            val ponto = ancora.posicaoEm(instante)
            val destino = LatLng(ponto.latitude, ponto.longitude)
            val posicao = if (f >= 1f) destino else interpolar(inicio, destino, f)
            if (regiao.algumVisivel(estado.position, posicao)) estado.position = posicao
            val rumoTrecho = ancora.rumoEm(instante)
            val rumoAnterior = rumoTracado.value
            if (rumoAnterior == null || GeoUtils.diferencaDeRumo(rumoTrecho, rumoAnterior) > GIRO_MINIMO_GRAUS) {
                rumoTracado.value = rumoTrecho
            }
            if (f >= 1f && ancora.parado(instante)) {
                // Parado no fim da janela: espera um ping novo (que reinicia o efeito) ou o retorno.
                delay(PROJECAO_RETORNO_MS - (instante - ancora.instanteMs))
            } else {
                delay(PASSO_PROJECAO_MS)
            }
        }
        memoria.ancora = null
        rumoTracado.value = null
        val volta = estado.position
        deslizar(
            estado, volta, alvo, animarAtual, regiao, ciclo,
            DeslizePolicy.duracaoMs(
                veiculoAtual.fonte, null,
                GeoUtils.distanciaMetros(volta.latitude, volta.longitude, alvo.latitude, alvo.longitude)
            ).coerceAtMost(MAXIMO_ALCANCE_TRACADO_MS)
        )
    }

    // Interpolar o rumo evita o "pisca" de direção entre pings.
    val rumoAlvo = rumoTracado.value ?: veiculo.direcaoGraus ?: 0f
    val rumoContinuo = rumoMaisPerto(memoria.rumoDesenhado ?: rumoAlvo, rumoAlvo)
    memoria.rumoDesenhado = rumoContinuo
    val rumo by animateFloatAsState(
        targetValue = rumoContinuo,
        animationSpec = tween(if (animar) DURACAO_GIRO_MS else 0),
        label = "rumo-${veiculo.chave}"
    )

    Marker(
        state = estado,
        icon = icone,
        anchor = Offset(.5f, .5f),
        alpha = alpha,
        rotation = rumo - rumoCamera,
        flat = false,
        zIndex = zIndex,
        title = veiculo.linhaCodigo,
        snippet = veiculo.prefixo,
        onClick = { onClick(veiculo.chave); true }
    )
}

/**
 * Linha reta até o GPS em [duracaoMs] (ver [DeslizePolicy]), ou direto quando
 * não vale animar. Anda em passos de [PASSO_PROJECAO_MS], como a projeção: um
 * deslize de até 2 min quadro a quadro, em 150 marcadores, pesaria no mapa.
 */
private suspend fun deslizar(
    estado: MarkerState,
    inicio: LatLng,
    alvo: LatLng,
    animar: Boolean,
    regiao: RegiaoVisivel,
    ciclo: Lifecycle,
    duracaoMs: Long
) {
    // Fora da tela ninguém vê o deslize: vai direto, sem gastar quadros.
    if (!animar || duracaoMs <= 0 || inicio == alvo || !regiao.algumVisivel(inicio, alvo)) {
        estado.position = alvo
        return
    }
    // Interrompido por um ping novo (o efeito reinicia), o próximo parte de onde este parou.
    val comeco = System.currentTimeMillis()
    while (true) {
        ciclo.esperarTelaVisivel()
        val f = ((System.currentTimeMillis() - comeco).toFloat() / duracaoMs).coerceAtMost(1f)
        val posicao = if (f >= 1f) alvo else interpolar(inicio, alvo, f)
        // Saiu da tela no meio do caminho: não redesenha, mas o tempo segue contando.
        if (f >= 1f || regiao.algumVisivel(estado.position, posicao)) estado.position = posicao
        if (f >= 1f) return
        delay(PASSO_PROJECAO_MS)
    }
}

private fun interpolar(a: LatLng, b: LatLng, f: Float) = LatLng(
    a.latitude + (b.latitude - a.latitude) * f,
    a.longitude + (b.longitude - a.longitude) * f
)

/**
 * A região visível do mapa, lida no máximo uma vez por [PASSO_PROJECAO_MS] e
 * dividida por todos os marcadores. Antes cada marcador perguntava ao Maps a
 * cada passo: com 150 marcadores, ~1.500 consultas por segundo na thread
 * principal. Os efeitos rodam todos na thread principal, então não há disputa.
 */
internal class RegiaoVisivel(private val camera: CameraPositionState) {
    private var limites: LatLngBounds? = null
    private var lidaEm = Long.MIN_VALUE

    /** Sem projeção ainda (mapa carregando), anima: é o comportamento de antes. */
    fun algumVisivel(a: LatLng, b: LatLng): Boolean {
        val agora = SystemClock.uptimeMillis()
        if (lidaEm == Long.MIN_VALUE || agora - lidaEm >= PASSO_PROJECAO_MS) {
            limites = camera.projection?.visibleRegion?.latLngBounds
            lidaEm = agora
        }
        val atuais = limites ?: return true
        return atuais.contains(a) || atuais.contains(b)
    }
}

/**
 * Com o app em segundo plano ninguém vê o marcador: o laço espera a tela
 * voltar, em vez de seguir até [PROJECAO_RETORNO_MS] com a tela apagada. A
 * posição vem do relógio, então na volta o marcador já está onde deveria.
 */
private suspend fun Lifecycle.esperarTelaVisivel() {
    if (!currentState.isAtLeast(Lifecycle.State.STARTED)) {
        currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) }
    }
}

private data class ChaveIcone(
    val cor: Int,
    val escuro: Boolean,
    val tamanho: MarkerIcons.Tamanho,
    val congelado: Boolean,
    val densidade: Float
)

internal fun indiceDaLinha(selecionadas: List<LinhaSelecionada>, veiculo: Veiculo): Int =
    selecionadas.indexOfFirst { linha -> linha.corresponde(veiculo) }

internal fun corDoVeiculo(veiculo: Veiculo, indice: Int, escuro: Boolean): Int {
    if (indice < 0) return CoresLinha.argb(CoresLinha.hue(veiculo.fonte, veiculo.linhaCodigo), escuro)
    val selecao = when (veiculo.fonte) {
        Fonte.DETRO -> LinhaSelecionada.Detro(veiculo.linhaCodigo, "")
        Fonte.SPPO -> LinhaSelecionada.Sppo(veiculo.linhaCodigo)
        Fonte.BRT -> LinhaSelecionada.Brt(veiculo.linhaCodigo)
    }
    return CoresLinha.argbDaSelecao(selecao, indice, escuro)
}
