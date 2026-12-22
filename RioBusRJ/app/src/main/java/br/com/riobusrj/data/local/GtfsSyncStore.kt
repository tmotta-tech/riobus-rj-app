package br.com.riobusrj.data.local

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import br.com.riobusrj.data.repository.GtfsSyncState
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import java.io.IOException

private val Context.gtfsSyncDataStore by preferencesDataStore(name = "gtfs_sync")

/**
 * Persistência do estado de sincronização condicional do GTFS (ETag, data de
 * conteúdo, instante da última checagem e piso de retentativa por falha).
 *
 * Vive em DataStore, e não como arquivo dentro do diretório de gerações,
 * porque precisa existir mesmo ANTES de qualquer geração baixada (bootstrap,
 * ou instalação nova) e porque uma checagem "sem mudança" (304) só precisa
 * trocar um carimbo de hora sem tocar em nenhum arquivo de conteúdo — o
 * DataStore já dá essa troca atômica sem reabrir o desenho de geração
 * existente. `generationId` amarra o registro à geração certa: quem lê decide
 * (via `GtfsSyncPolicy.estadoParaGeracao`) se o que está salvo ainda vale.
 */
class GtfsSyncStore(private val context: Context) {

    private object Chaves {
        val generationId = stringPreferencesKey("generation_id")
        val etag = stringPreferencesKey("etag")
        val contentDateMs = longPreferencesKey("content_date_ms")
        val checkedAtMs = longPreferencesKey("checked_at_ms")
        val proximaTentativaPermitidaMs = longPreferencesKey("proxima_tentativa_permitida_ms")
    }

    suspend fun ler(): GtfsSyncState {
        val prefs = context.gtfsSyncDataStore.data
            .catch { erro -> if (erro is IOException) emit(emptyPreferences()) else throw erro }
            .first()
        return GtfsSyncState(
            generationId = prefs[Chaves.generationId],
            etag = prefs[Chaves.etag],
            contentDateMs = prefs[Chaves.contentDateMs],
            checkedAtMs = prefs[Chaves.checkedAtMs],
            proximaTentativaPermitidaMs = prefs[Chaves.proximaTentativaPermitidaMs]
        )
    }

    /** Publica o estado completo de uma checagem bem-sucedida (304 confirmando o atual, ou 200 novo). */
    suspend fun salvar(estado: GtfsSyncState) {
        context.gtfsSyncDataStore.edit { prefs ->
            prefs.clear()
            estado.generationId?.let { prefs[Chaves.generationId] = it }
            estado.etag?.let { prefs[Chaves.etag] = it }
            estado.contentDateMs?.let { prefs[Chaves.contentDateMs] = it }
            estado.checkedAtMs?.let { prefs[Chaves.checkedAtMs] = it }
            estado.proximaTentativaPermitidaMs?.let { prefs[Chaves.proximaTentativaPermitidaMs] = it }
        }
    }

    /** Só grava o piso de retentativa, preservando etag/data/checkedAt do último sucesso conhecido. */
    suspend fun registrarFalha(proximaTentativaPermitidaMs: Long) {
        context.gtfsSyncDataStore.edit { prefs ->
            prefs[Chaves.proximaTentativaPermitidaMs] = proximaTentativaPermitidaMs
        }
    }
}
