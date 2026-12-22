package br.com.riobusrj.data.local

import android.content.Context
import androidx.core.content.pm.PackageInfoCompat
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import br.com.riobusrj.update.AtualizacaoEstado
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException

private val Context.atualizacaoDataStore by preferencesDataStore(name = "atualizacao")

/**
 * Persistência do que sobrevive ao processo: quando foi a última verificação e
 * qual APK (se algum) já foi baixado e verificado. Progresso de download e
 * erros transitórios vivem no `WorkInfo` do WorkManager, não aqui — só o que
 * precisa aparecer para o usuário mesmo depois do app (ou o worker) ter sido
 * encerrado é que entra no DataStore.
 */
class AtualizacaoStore(private val context: Context) {

    @Serializable
    private data class ProntaPersistida(
        val versionCode: Int,
        val versionName: String,
        val caminhoArquivo: String,
        val tamanhoBytes: Long,
        val notas: String? = null
    )

    private val json = Json { ignoreUnknownKeys = true }

    private val preferencias = context.atualizacaoDataStore.data
        .catch { erro -> if (erro is IOException) emit(emptyPreferences()) else throw erro }

    private val chaveUltimaVerificacao = longPreferencesKey("ultima_verificacao_ms")
    private val chavePronta = stringPreferencesKey("pronta_v1")
    private val chaveFalhaInstalacao = intPreferencesKey("falha_instalacao_na_versao")

    val ultimaVerificacaoMs: Flow<Long?> = preferencias
        .map { it[chaveUltimaVerificacao] }
        .distinctUntilChanged()

    suspend fun salvarUltimaVerificacao(agoraMs: Long) {
        context.atualizacaoDataStore.edit { it[chaveUltimaVerificacao] = agoraMs }
    }

    val pronta: Flow<AtualizacaoEstado.Pronta?> = preferencias
        .map { prefs -> prefs[chavePronta]?.let(::decodificarPronta) }
        .distinctUntilChanged()

    suspend fun salvarPronta(pronta: AtualizacaoEstado.Pronta) {
        val persistida = ProntaPersistida(
            versionCode = pronta.versionCode,
            versionName = pronta.versionName,
            caminhoArquivo = pronta.caminhoArquivo,
            tamanhoBytes = pronta.tamanhoBytes,
            notas = pronta.notas
        )
        context.atualizacaoDataStore.edit { it[chavePronta] = json.encodeToString(persistida) }
    }

    /** Chamado após instalar, ou quando o app-start detecta que o arquivo ficou obsoleto. */
    suspend fun limparPronta() {
        context.atualizacaoDataStore.edit { it.remove(chavePronta) }
    }

    /**
     * A atualização automática falhou (verificação do pacote ou recusa do
     * instalador) e o usuário ainda não foi avisado. Guarda a versão instalada
     * no momento da falha: assim o aviso some sozinho quando o app é atualizado
     * por qualquer via, sem depender de alguém limpar o registro.
     */
    val falhaInstalacao: Flow<Boolean> = preferencias
        .map { prefs -> prefs[chaveFalhaInstalacao]?.let { it == versionCodeInstalado() } ?: false }
        .distinctUntilChanged()

    suspend fun marcarFalhaInstalacao() {
        val instalada = versionCodeInstalado() ?: return
        context.atualizacaoDataStore.edit { it[chaveFalhaInstalacao] = instalada }
    }

    suspend fun limparFalhaInstalacao() {
        context.atualizacaoDataStore.edit { it.remove(chaveFalhaInstalacao) }
    }

    private fun versionCodeInstalado(): Int? = try {
        PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0)).toInt()
    } catch (_: Exception) {
        null
    }

    private fun decodificarPronta(valor: String): AtualizacaoEstado.Pronta? = try {
        val p = json.decodeFromString<ProntaPersistida>(valor)
        AtualizacaoEstado.Pronta(
            versionCode = p.versionCode,
            versionName = p.versionName,
            caminhoArquivo = p.caminhoArquivo,
            tamanhoBytes = p.tamanhoBytes,
            notas = p.notas
        )
    } catch (_: Exception) {
        null
    }
}
