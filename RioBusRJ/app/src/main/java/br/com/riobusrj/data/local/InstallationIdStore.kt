package br.com.riobusrj.data.local

import android.content.Context
import android.content.SharedPreferences
import br.com.riobusrj.data.network.InstallationIdProvider
import java.util.UUID

internal interface InstallationIdPreferences {
    fun read(): String?
    fun write(value: String): Boolean
}

class InstallationIdStore internal constructor(
    private val preferences: InstallationIdPreferences,
) : InstallationIdProvider {

    constructor(context: Context) : this(
        SharedPreferencesInstallationIdPreferences(
            context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE),
        ),
    )

    @Synchronized
    override fun get(): String {
        preferences.read()?.takeIf(::isValidVersionFourUuid)?.let { return it }

        val generated = UUID.randomUUID().toString()
        check(preferences.write(generated)) { "Não foi possível persistir o identificador da instalação" }
        return generated
    }

    private fun isValidVersionFourUuid(value: String): Boolean {
        val uuid = runCatching { UUID.fromString(value) }.getOrNull() ?: return false
        return uuid.version() == 4 && uuid.toString().equals(value, ignoreCase = true)
    }

    private companion object {
        const val PREFERENCES_NAME = "installacao"
    }
}

internal class SharedPreferencesInstallationIdPreferences(
    private val preferences: SharedPreferences,
) : InstallationIdPreferences {
    override fun read(): String? = preferences.getString(INSTALLATION_ID_KEY, null)

    override fun write(value: String): Boolean {
        val previousValue = preferences.getString(INSTALLATION_ID_KEY, null)
        if (preferences.edit().putString(INSTALLATION_ID_KEY, value).commit()) return true

        val restore = preferences.edit()
        if (previousValue == null) {
            restore.remove(INSTALLATION_ID_KEY)
        } else {
            restore.putString(INSTALLATION_ID_KEY, previousValue)
        }
        restore.commit()
        return false
    }

    private companion object {
        const val INSTALLATION_ID_KEY = "id"
    }
}
