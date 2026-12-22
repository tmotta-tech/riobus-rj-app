package br.com.riobusrj.data.repository

import android.os.StrictMode
import android.os.strictmode.DiskReadViolation
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 28)
class RepositoryStrictModeInstrumentedTest {
    @Test
    fun consultasDeIdadeNaoLeemDiscoNaThreadPrincipal() {
        val instrumentacao = InstrumentationRegistry.getInstrumentation()
        val contexto = instrumentacao.targetContext
        val cliente = OkHttpClient()
        val violacoes = CopyOnWriteArrayList<android.os.strictmode.Violation>()

        instrumentacao.runOnMainSync {
            val politicaAnterior = StrictMode.getThreadPolicy()
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder(politicaAnterior)
                    .detectDiskReads()
                    .penaltyListener(Executor(Runnable::run), violacoes::add)
                    .build()
            )
            try {
                runBlocking {
                    GtfsRepository(contexto, cliente).idadeDias()
                    CatalogoRepository(contexto, cliente).cacheVencido()
                }
            } finally {
                StrictMode.setThreadPolicy(politicaAnterior)
            }
        }

        assertTrue(
            "leituras de disco na main: ${violacoes.joinToString { it.stackTraceToString() }}",
            violacoes.none { it is DiskReadViolation }
        )
    }
}
