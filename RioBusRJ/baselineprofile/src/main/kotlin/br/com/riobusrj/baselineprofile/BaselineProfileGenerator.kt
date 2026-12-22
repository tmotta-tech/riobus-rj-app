package br.com.riobusrj.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Gera `app/src/main/baseline-prof.txt` e o perfil de inicialização.
 *
 *     ./gradlew :app:generateBaselineProfile
 *
 * Exige aparelho ou o dispositivo gerenciado `pixel6Api34` declarado no
 * módulo. O resultado é commitado: quem só compila o app não precisa de
 * aparelho nenhum.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val regra = BaselineProfileRule()

    @Test
    fun gerarInicio() = regra.collect(
        packageName = pacoteAlvo,
        outputFilePrefix = "inicio",
        includeInStartupProfile = true
    ) {
        inicializarApp()
    }

    @Test
    fun gerarInteracoes() = regra.collect(
        packageName = pacoteAlvo,
        outputFilePrefix = "interacoes"
    ) {
        percursoCritico()
    }
}
