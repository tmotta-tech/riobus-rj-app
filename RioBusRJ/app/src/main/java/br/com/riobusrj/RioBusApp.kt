package br.com.riobusrj

import android.app.Application
import androidx.core.content.pm.PackageInfoCompat
import br.com.riobusrj.data.local.AtualizacaoStore
import br.com.riobusrj.data.local.FavoritosStore
import br.com.riobusrj.data.local.InstallationIdStore
import br.com.riobusrj.data.local.RetratoFrotaStore
import br.com.riobusrj.data.local.PrecisaoPrevisaoStore
import br.com.riobusrj.data.network.HttpClientFactory
import br.com.riobusrj.data.repository.AtualizacaoRepository
import br.com.riobusrj.data.repository.CatalogoRepository
import br.com.riobusrj.data.repository.DetroTracadoRepository
import br.com.riobusrj.data.repository.GtfsRepository
import br.com.riobusrj.data.repository.VeiculosRepository
import br.com.riobusrj.update.AtualizacaoScheduler
import br.com.riobusrj.util.CrashReporter
import br.com.riobusrj.util.NetworkMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import java.io.File

/**
 * Service locator simples (sem framework de DI — menos dependências,
 * APK menor, superfície de ataque menor).
 */
class RioBusApp : Application() {

    private val escopo = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        CrashReporter.instalar(this) // handler global de crash (arquivo local)
        if (BuildConfig.AUTO_UPDATE_ENABLED) {
            AtualizacaoScheduler.agendarVerificacaoPeriodica(this)
            escopo.launch {
                // Um APK que a versão instalada já alcançou (foi instalado por
                // este fluxo ou por outra via) não serve mais para nada.
                val instalada = versionCodeInstalado()
                atualizacaoRepository.limparObsoletos(instalada)
                val pronta = atualizacaoStore.pronta.first()
                if (pronta != null &&
                    (instalada >= pronta.versionCode || !File(pronta.caminhoArquivo).isFile)
                ) {
                    atualizacaoStore.limparPronta()
                }
            }
        }
    }

    private fun versionCodeInstalado(): Int {
        val info = packageManager.getPackageInfo(packageName, 0)
        return PackageInfoCompat.getLongVersionCode(info).toInt()
    }

    val installationIdStore by lazy { InstallationIdStore(this) }
    val httpClient by lazy {
        HttpClientFactory.create(cacheDir, installationIdStore, BuildConfig.WORKER_URL, BuildConfig.VERSION_NAME)
    }
    val veiculosRepository by lazy { VeiculosRepository(httpClient) }
    val catalogoRepository by lazy { CatalogoRepository(this, httpClient) }
    val gtfsRepository by lazy { GtfsRepository(this, httpClient) }
    internal val detroTracadoRepository by lazy { DetroTracadoRepository(httpClient) }
    val favoritosStore by lazy { FavoritosStore(this) }
    val networkMonitor by lazy { NetworkMonitor(this) }
    val atualizacaoStore by lazy { AtualizacaoStore(this) }
    internal val precisaoPrevisaoStore by lazy { PrecisaoPrevisaoStore(this) }
    internal val retratoFrotaStore by lazy { RetratoFrotaStore(this) }
    val atualizacaoRepository by lazy { AtualizacaoRepository(this, httpClient) }
}
