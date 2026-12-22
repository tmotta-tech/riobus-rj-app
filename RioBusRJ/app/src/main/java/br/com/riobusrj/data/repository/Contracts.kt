package br.com.riobusrj.data.repository

import br.com.riobusrj.data.source.IndiceParadas
import br.com.riobusrj.data.model.LinhaDetro
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.Veiculo
import br.com.riobusrj.data.model.ResultadoWorker
import br.com.riobusrj.data.model.FaixaHorarioGtfs
import br.com.riobusrj.data.model.ParadaLinhaGtfs
import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.data.model.AppConfigRemota
import br.com.riobusrj.data.model.TracadoLinha
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * Interfaces dos colaboradores do MainViewModel. Existem para permitir fakes
 * nos testes (o data-layer isola a implementação real por trás delas).
 */

/** Resultado detalhado da consulta direta SPPO pela ITS, com cobertura por linha. */
data class ResultadoSppoDireto(
    val veiculos: List<Veiculo>,
    val linhasAtendidas: Set<String>,
    val coberturaParcial: Boolean
)

interface VeiculosRepo {
    suspend fun buscarConfigApp(): AppConfigRemota? = null

    suspend fun buscarViaWorker(
        sppoCodigos: Set<String>,
        brtTodos: Boolean,
        brtCodigos: Set<String>,
        detroLinhas: List<LinhaDetro>
    ): ResultadoWorker

    suspend fun buscarDetro(linha: LinhaDetro): List<Veiculo>
    suspend fun buscarSppo(linhas: Set<String>, janelaSegundos: Long = 60): List<Veiculo>
    suspend fun buscarSppoDetalhado(linhas: Set<String>, janelaSegundos: Long = 60): ResultadoSppoDireto {
        val normalizadas = linhas.map { it.trim().uppercase() }.filter(String::isNotEmpty).toSet()
        return ResultadoSppoDireto(
            veiculos = buscarSppo(linhas, janelaSegundos),
            linhasAtendidas = normalizadas,
            coberturaParcial = false
        )
    }
    suspend fun buscarBrt(linhaFiltro: String? = null): List<Veiculo>
    /** Serviço SPPO → route_ids que a frota ao vivo informa (Worker `/sppo/servicos`); null se indisponível. */
    suspend fun buscarServicosSppo(): Map<String, List<String>>? = null
}

interface CatalogoRepo {
    suspend fun obterCatalogo(forcarRede: Boolean = false): List<LinhaDetro>
    suspend fun cacheVencido(): Boolean
}

/** Resultado de uma checagem condicional: índice sempre presente, `modificado` diz se veio conteúdo novo. */
data class ResultadoVerificacaoGtfs(val indice: Map<String, String>, val modificado: Boolean)

interface GtfsRepo {
    suspend fun indiceLocal(): Map<String, String>
    /** Idade em dias do CONTEÚDO local (Last-Modified do feed no Worker), não da data em que foi baixado. */
    suspend fun idadeDias(): Long?
    suspend fun baixarAtualizar(): Map<String, String>
    /** Traçado (lista de pontos) de uma rota pelo código; vazio se indisponível. */
    suspend fun tracadoDaRota(codigo: String): List<Pair<Double, Double>>
    /** `direction_id` (0 ida, 1 volta) → traçado daquele sentido; vazio se o GTFS local não tem. */
    suspend fun tracadosPorSentido(codigo: String): Map<Int, List<Pair<Double, Double>>> = emptyMap()
    suspend fun paradasDaRota(codigo: String): List<ParadaLinhaGtfs> = emptyList()
    suspend fun frequenciasDaRota(codigo: String): List<FaixaHorarioGtfs> = emptyList()
    /** Códigos de linha com parada a até [raioMetros], da mais próxima para a mais distante. */
    suspend fun linhasPerto(latitude: Double, longitude: Double, raioMetros: Double): List<String> = emptyList()
    /** Parada → linhas do GTFS ativo, montado na primeira chamada; null sem GTFS. */
    suspend fun indiceParadas(): IndiceParadas? = null
    /** true quando nenhum serviço do feed local opera de hoje em diante (feed expirado). */
    suspend fun calendarioVencido(): Boolean = false
    /** Último dia (YYYYMMDD) da programação local, se já passou; null se ainda vale ou não se sabe. */
    suspend fun programacaoVencidaEm(): Int? = null
    /** Soma a tabela serviço → route_id da frota ao vivo à já guardada; true se ela mudou. */
    suspend fun salvarServicosSppo(servicos: Map<String, List<String>>): Boolean = false
    /** Quando a tabela serviço → route_id foi gravada pela última vez; null se nunca. */
    suspend fun servicosSppoAtualizadoEm(): Long? = null
    /**
     * Decide, sem tocar rede, se está na hora de checar o Worker de novo
     * (idade da última checagem bem-sucedida, calendário vencido, recuo de
     * falha). Default `false` (nunca auto-sincroniza sozinho) pelo mesmo
     * motivo de [calendarioVencido]: mantém fakes de teste antigos e
     * implementações futuras que não o sobrescrevem sem rede surpresa.
     */
    suspend fun deveVerificar(maxAgeDias: Long): Boolean = false
    /**
     * Checagem condicional (`If-None-Match`) com o Worker. Em "sem mudança"
     * (304) só avança o instante da checagem; em conteúdo novo (200) baixa,
     * valida e aplica como geração atômica nova. Falhas preservam a geração
     * atual e NÃO avançam o instante da checagem, para a próxima chamada
     * tentar de novo. Default delega a `baixarAtualizar()` como sempre
     * "modificado", preservando o comportamento de fakes de teste antigos.
     */
    suspend fun verificarEAtualizar(): ResultadoVerificacaoGtfs =
        ResultadoVerificacaoGtfs(baixarAtualizar(), modificado = true)
}

interface FavoritosRepo {
    val favoritos: Flow<List<LinhaSelecionada>>
    val tema: Flow<String>
    val ocultarInativos: Flow<Boolean>
    /** Etiqueta com o código da linha ao lado de cada ônibus no mapa. */
    val mostrarNomes: Flow<Boolean>
        get() = flowOf(false)
    val alertas: Flow<List<AlertaParada>>
        get() = flowOf(emptyList())
    /** Traçados GTFS visíveis no mapa; ligado por padrão. */
    val tracadosAtivos: Flow<Boolean>
        get() = flowOf(true)
    suspend fun salvar(linhas: List<LinhaSelecionada>)
    suspend fun salvarTema(tema: String)
    suspend fun salvarOcultarInativos(valor: Boolean)
    suspend fun salvarMostrarNomes(valor: Boolean) = Unit
    suspend fun salvarAlertas(alertas: List<AlertaParada>) = Unit
    suspend fun salvarTracadosAtivos(valor: Boolean) = Unit
    /** Modo extra: traçados de todas as linhas, não só até três. Desligado por padrão. */
    val tracadosTodasLinhas: Flow<Boolean>
        get() = flowOf(false)
    suspend fun salvarTracadosTodasLinhas(valor: Boolean) = Unit
    /** Camada de trânsito do Google no mapa. Desligada por padrão. */
    val transitoAtivo: Flow<Boolean>
        get() = flowOf(false)
    suspend fun salvarTransitoAtivo(valor: Boolean) = Unit
    /** Ônibus andando sobre o traçado entre uma posição e outra. Ligado por padrão. */
    val projecaoTracado: Flow<Boolean>
        get() = flowOf(true)
    suspend fun salvarProjecaoTracado(valor: Boolean) = Unit
    /** Última configuração remota válida, no formato do `/config` (sem a mensagem). */
    val configRemotaSalva: Flow<String?>
        get() = flowOf(null)
    suspend fun salvarConfigRemota(json: String) = Unit
    /** Cartão "Próximo no seu ponto" sobre o mapa. Ligado por padrão. */
    val cartaoProximoAtivo: Flow<Boolean>
        get() = flowOf(true)
    suspend fun salvarCartaoProximoAtivo(valor: Boolean) = Unit
    /** Dica única do toque longo para marcar o lugar de embarque do DETRO. */
    val dicaMarcarVista: Flow<Boolean>
        get() = flowOf(false)
    suspend fun salvarDicaMarcarVista() = Unit
    /** versionCode cujas novidades já foram mostradas; null antes da primeira vez. */
    val ultimaVersaoVista: Flow<Int?>
        get() = flowOf(null)
    suspend fun salvarUltimaVersaoVista(versionCode: Int) = Unit
    /**
     * Em dados móveis (rede medida), consultar a cada 30 s em vez de 15 s.
     * Desligado por padrão: é na rua, em dados móveis, que a posição mais
     * recente faz mais falta.
     */
    val economizarDadosMoveis: Flow<Boolean>
        get() = flowOf(false)
    suspend fun salvarEconomizarDadosMoveis(valor: Boolean) = Unit
    /** Seguir consultando por ~3 min depois de sair do mapa. Desligado por padrão. */
    val atualizarAoSair: Flow<Boolean>
        get() = flowOf(false)
    suspend fun salvarAtualizarAoSair(valor: Boolean) = Unit
    /** Avisos de proximidade por notificação com o app fechado. Desligado por padrão. */
    val avisosSegundoPlano: Flow<Boolean>
        get() = flowOf(false)
    suspend fun salvarAvisosSegundoPlano(valor: Boolean) = Unit
    /** Linhas já acompanhadas, mais recente primeiro — o grupo Favoritas do seletor. */
    val favoritas: Flow<List<LinhaSelecionada>>
        get() = flowOf(emptyList())
    suspend fun salvarFavoritas(linhas: List<LinhaSelecionada>) = Unit
    /** Centraliza o mapa no usuário ao abrir; senão abre onde parou. Ligado por padrão. */
    val abrirNaLocalizacao: Flow<Boolean>
        get() = flowOf(true)
    suspend fun salvarAbrirNaLocalizacao(valor: Boolean) = Unit
}

/** Contrato independente do GTFS para geometrias dinâmicas do DETRO. */
interface TracadoRepo {
    /** Falhas parciais não derrubam a tela; linhas sem geometria são omitidas. */
    suspend fun tracados(linhas: List<LinhaDetro>): List<TracadoLinha>
}

object EmptyTracadoRepo : TracadoRepo {
    override suspend fun tracados(linhas: List<LinhaDetro>): List<TracadoLinha> = emptyList()
}
