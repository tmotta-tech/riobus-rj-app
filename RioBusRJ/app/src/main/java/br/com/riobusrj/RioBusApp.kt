package br.com.riobusrj

import android.app.Application
import br.com.riobusrj.data.local.FavoritosStore
import br.com.riobusrj.data.network.HttpClientFactory
import br.com.riobusrj.data.repository.GtfsRepository
import br.com.riobusrj.data.repository.VeiculosRepository
import br.com.riobusrj.util.CrashReporter
import br.com.riobusrj.util.NetworkMonitor

/**
 * Service locator simples (sem framework de DI — menos dependências,
 * APK menor, superfície de ataque menor).
 */
class RioBusApp : Application() {

    override fun onCreate() {
        super.onCreate()
        CrashReporter.instalar(this) // handler global de crash (arquivo local)
    }

    val httpClient by lazy { HttpClientFactory.create(this) }
    val veiculosRepository by lazy { VeiculosRepository(httpClient) }
    val gtfsRepository by lazy { GtfsRepository(this, httpClient) }
    val favoritosStore by lazy { FavoritosStore(this) }
    val networkMonitor by lazy { NetworkMonitor(this) }
}
