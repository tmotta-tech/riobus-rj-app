package br.com.riobusrj.data.local

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import br.com.riobusrj.data.model.LinhaSelecionada
import br.com.riobusrj.data.model.AlertaParada
import br.com.riobusrj.data.repository.FavoritosRepo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException

private val Context.dataStore by preferencesDataStore(name = "favoritos")

internal object ListaLinhasCodec {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class ListaPersistida(
        val versao: Int = 1,
        val linhas: List<String> = emptyList()
    )

    fun codificar(linhas: List<LinhaSelecionada>): String =
        json.encodeToString(ListaPersistida(linhas = linhas.map(LinhaSelecionada::serializar)))

    fun decodificar(valor: String): List<LinhaSelecionada> = try {
        json.decodeFromString<ListaPersistida>(valor).linhas
            .mapNotNull(LinhaSelecionada::desserializar)
            .distinctBy(LinhaSelecionada::chaveId)
    } catch (_: Exception) {
        emptyList()
    }
}

internal object AlertasCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun codificar(alertas: List<AlertaParada>): String = json.encodeToString(alertas)

    fun decodificar(valor: String): List<AlertaParada> = try {
        json.decodeFromString<List<AlertaParada>>(valor).distinctBy(AlertaParada::id)
    } catch (_: Exception) {
        emptyList()
    }
}

/**
 * Persistência das linhas selecionadas/favoritas (DataStore Preferences).
 * Armazena apenas códigos públicos de linhas — nenhum dado pessoal.
 */
class FavoritosStore(private val context: Context) : FavoritosRepo {

    /**
     * Fonte única das preferências.
     *
     * Antes cada propriedade abria seu próprio fluxo sobre `dataStore.data` e
     * repetia este mesmo `catch`. Como o DataStore reemite o `Preferences`
     * inteiro a cada escrita, salvar UMA opção acordava as seis e disparava
     * seis atualizações de estado — seis recomposições da tela. O
     * `distinctUntilChanged` de cada derivada abaixo corta isso na raiz.
     */
    private val preferencias = context.dataStore.data
        .catch { erro ->
            if (erro is IOException) emit(emptyPreferences()) else throw erro
        }

    private fun <T> derivar(ler: (Preferences) -> T): Flow<T> =
        preferencias.map(ler).distinctUntilChanged()

    private val chaveLegada = stringSetPreferencesKey("linhas")
    private val chaveOrdenada = stringPreferencesKey("linhas_ordenadas_v1")

    override val favoritos: Flow<List<LinhaSelecionada>> = derivar { prefs ->
        prefs[chaveOrdenada]?.let(ListaLinhasCodec::decodificar)
            ?: (prefs[chaveLegada] ?: emptySet())
                .mapNotNull(LinhaSelecionada::desserializar)
                .distinctBy(LinhaSelecionada::chaveId)
    }

    override suspend fun salvar(linhas: List<LinhaSelecionada>) {
        context.dataStore.edit { prefs ->
            prefs[chaveOrdenada] = ListaLinhasCodec.codificar(linhas)
            prefs.remove(chaveLegada)
        }
    }

    // ---- ocultar veículos inativos no mapa ----

    private val chaveOcultar = booleanPreferencesKey("ocultar_inativos")

    override val ocultarInativos: Flow<Boolean> = derivar { prefs -> prefs[chaveOcultar] ?: false }

    override suspend fun salvarOcultarInativos(valor: Boolean) {
        context.dataStore.edit { prefs -> prefs[chaveOcultar] = valor }
    }

    // ---- tema (auto | claro | escuro) ----

    private val chaveTema = stringPreferencesKey("tema")

    override val tema: Flow<String> = derivar { prefs -> prefs[chaveTema] ?: "auto" }

    override suspend fun salvarTema(tema: String) {
        context.dataStore.edit { prefs -> prefs[chaveTema] = tema }
    }

    // ---- etiquetas com o código da linha no mapa ----

    private val chaveMostrarNomes =
        booleanPreferencesKey("mostrar_nomes")

    override val mostrarNomes: Flow<Boolean> = derivar { prefs -> prefs[chaveMostrarNomes] ?: false }

    override suspend fun salvarMostrarNomes(valor: Boolean) {
        context.dataStore.edit { prefs -> prefs[chaveMostrarNomes] = valor }
    }

    private val chaveAlertas = stringPreferencesKey("alertas_parada_v1")

    override val alertas: Flow<List<AlertaParada>> =
        derivar { prefs -> prefs[chaveAlertas]?.let(AlertasCodec::decodificar).orEmpty() }

    override suspend fun salvarAlertas(alertas: List<AlertaParada>) {
        context.dataStore.edit { prefs -> prefs[chaveAlertas] = AlertasCodec.codificar(alertas) }
    }

    private val chaveTracadosAtivos = booleanPreferencesKey("tracados_ativos")

    override val tracadosAtivos: Flow<Boolean> =
        derivar { prefs -> prefs[chaveTracadosAtivos] ?: true }

    override suspend fun salvarTracadosAtivos(valor: Boolean) {
        context.dataStore.edit { prefs -> prefs[chaveTracadosAtivos] = valor }
    }

    private val chaveTracadosTodasLinhas = booleanPreferencesKey("tracados_todas_linhas")

    override val tracadosTodasLinhas: Flow<Boolean> =
        derivar { prefs -> prefs[chaveTracadosTodasLinhas] ?: false }

    override suspend fun salvarTracadosTodasLinhas(valor: Boolean) {
        context.dataStore.edit { prefs -> prefs[chaveTracadosTodasLinhas] = valor }
    }

    private val chaveTransitoAtivo = booleanPreferencesKey("transito_ativo")

    override val transitoAtivo: Flow<Boolean> =
        derivar { prefs -> prefs[chaveTransitoAtivo] ?: false }

    override suspend fun salvarTransitoAtivo(valor: Boolean) {
        context.dataStore.edit { prefs -> prefs[chaveTransitoAtivo] = valor }
    }

    private val chaveProjecaoTracado = booleanPreferencesKey("projecao_tracado")

    override val projecaoTracado: Flow<Boolean> =
        derivar { prefs -> prefs[chaveProjecaoTracado] ?: true }

    override suspend fun salvarProjecaoTracado(valor: Boolean) {
        context.dataStore.edit { prefs -> prefs[chaveProjecaoTracado] = valor }
    }

    private val chaveConfigRemota = stringPreferencesKey("config_remota")

    override val configRemotaSalva: Flow<String?> = derivar { prefs -> prefs[chaveConfigRemota] }

    override suspend fun salvarConfigRemota(json: String) {
        context.dataStore.edit { prefs -> prefs[chaveConfigRemota] = json }
    }

    private val chaveCartaoProximoAtivo = booleanPreferencesKey("cartao_proximo_ativo")

    override val cartaoProximoAtivo: Flow<Boolean> =
        derivar { prefs -> prefs[chaveCartaoProximoAtivo] ?: true }

    override suspend fun salvarCartaoProximoAtivo(valor: Boolean) {
        context.dataStore.edit { prefs -> prefs[chaveCartaoProximoAtivo] = valor }
    }

    private val chaveDicaMarcarVista = booleanPreferencesKey("dica_marcar_vista")

    override val dicaMarcarVista: Flow<Boolean> =
        derivar { prefs -> prefs[chaveDicaMarcarVista] ?: false }

    override suspend fun salvarDicaMarcarVista() {
        context.dataStore.edit { prefs -> prefs[chaveDicaMarcarVista] = true }
    }

    private val chaveUltimaVersaoVista = intPreferencesKey("ultima_versao_vista")

    override val ultimaVersaoVista: Flow<Int?> =
        derivar { prefs -> prefs[chaveUltimaVersaoVista] }

    override suspend fun salvarUltimaVersaoVista(versionCode: Int) {
        context.dataStore.edit { prefs -> prefs[chaveUltimaVersaoVista] = versionCode }
    }

    private val chaveEconomizarDadosMoveis = booleanPreferencesKey("economizar_dados_moveis")

    override val economizarDadosMoveis: Flow<Boolean> =
        derivar { prefs -> prefs[chaveEconomizarDadosMoveis] ?: false }

    override suspend fun salvarEconomizarDadosMoveis(valor: Boolean) {
        context.dataStore.edit { prefs -> prefs[chaveEconomizarDadosMoveis] = valor }
    }

    private val chaveAtualizarAoSair = booleanPreferencesKey("atualizar_ao_sair")

    override val atualizarAoSair: Flow<Boolean> =
        derivar { prefs -> prefs[chaveAtualizarAoSair] ?: false }

    override suspend fun salvarAtualizarAoSair(valor: Boolean) {
        context.dataStore.edit { prefs -> prefs[chaveAtualizarAoSair] = valor }
    }

    private val chaveAvisosSegundoPlano = booleanPreferencesKey("avisos_segundo_plano")

    override val avisosSegundoPlano: Flow<Boolean> =
        derivar { prefs -> prefs[chaveAvisosSegundoPlano] ?: false }

    override suspend fun salvarAvisosSegundoPlano(valor: Boolean) {
        context.dataStore.edit { prefs -> prefs[chaveAvisosSegundoPlano] = valor }
    }

    private val chaveFavoritas = stringPreferencesKey("favoritas_v1")

    override val favoritas: Flow<List<LinhaSelecionada>> =
        derivar { prefs -> prefs[chaveFavoritas]?.let(ListaLinhasCodec::decodificar).orEmpty() }

    override suspend fun salvarFavoritas(linhas: List<LinhaSelecionada>) {
        context.dataStore.edit { prefs -> prefs[chaveFavoritas] = ListaLinhasCodec.codificar(linhas) }
    }

    private val chaveAbrirNaLocalizacao = booleanPreferencesKey("abrir_na_localizacao")

    override val abrirNaLocalizacao: Flow<Boolean> =
        derivar { prefs -> prefs[chaveAbrirNaLocalizacao] ?: true }

    override suspend fun salvarAbrirNaLocalizacao(valor: Boolean) {
        context.dataStore.edit { prefs -> prefs[chaveAbrirNaLocalizacao] = valor }
    }
}
