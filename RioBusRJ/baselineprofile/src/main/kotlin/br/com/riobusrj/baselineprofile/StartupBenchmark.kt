package br.com.riobusrj.baselineprofile

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Mede o ganho do perfil em vez de presumi-lo.
 *
 *     ./gradlew :baselineprofile:connectedBenchmarkAndroidTest
 *
 * `semPerfil` e `comPerfil` medem exatamente a mesma inicialização a frio; a
 * diferença entre os dois é o que o Baseline Profile entrega. Sem este par,
 * "adicionamos Baseline Profile" é uma afirmação sem número por trás.
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {

    @get:Rule
    val regra = MacrobenchmarkRule()

    @Test
    fun semPerfil() = medir(CompilationMode.None())

    @Test
    fun comPerfil() = medir(
        CompilationMode.Partial(baselineProfileMode = BaselineProfileMode.Require)
    )

    private fun medir(modo: CompilationMode) = regra.measureRepeated(
        packageName = pacoteAlvo,
        metrics = listOf(StartupTimingMetric()),
        compilationMode = modo,
        startupMode = StartupMode.COLD,
        iterations = 10
    ) {
        // Só a partida: o percurso completo mediria também a rede.
        pressHome()
        startActivityAndWait()
    }
}
