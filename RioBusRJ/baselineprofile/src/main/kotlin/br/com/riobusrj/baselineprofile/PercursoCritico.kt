package br.com.riobusrj.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until

/**
 * Pacote do app sob medição.
 *
 * A variante medida recebe `.internal` em `app/build.gradle.kts`. O
 * `targetContext` não pode ser usado aqui: em módulos `com.android.test` ele é
 * o APK de instrumentação, e o Macrobenchmark encerraria o próprio processo.
 */
internal const val pacoteAlvo = "br.com.riobusrj.internal"

private const val ESPERA_MS = 15_000L

/**
 * Rótulos procurados na tela. Precisam acompanhar `strings.xml`: um rótulo
 * que não existe mais faz cada iteração esperar [ESPERA_MS] à toa — foi o que
 * estourou o limite de 60 min do CI depois do redesenho da 2.0.
 */
private const val DESC_CONFIGURACOES = "Abrir configurações"
private const val TEXTO_ESCOLHER = "Escolher linhas"
private const val TEXTO_BUSCA = "Número, destino ou bairro"
private const val TEXTO_CONFIGURACOES = "Configurações"

internal fun MacrobenchmarkScope.inicializarApp() {
    pressHome()
    startActivityAndWait()
    device.wait(Until.hasObject(By.desc(DESC_CONFIGURACOES)), ESPERA_MS)
    device.waitForIdle()
}

/**
 * O caminho que o usuário percorre nos primeiros segundos: abrir o app, ver o
 * mapa, abrir o seletor de linhas em tela cheia e buscar uma linha, e depois
 * as configurações.
 *
 * É esse percurso que vira o perfil compilado AOT. Cada passo é tolerante a não
 * encontrar o alvo: uma geração que falha por causa de um seek de UI não
 * produz perfil nenhum, e nenhum perfil é pior que um perfil incompleto.
 */
internal fun MacrobenchmarkScope.percursoCritico() {
    inicializarApp()

    // Instalação limpa, sem linhas: a barra inferior mostra "Escolher linhas".
    device.findObject(By.text(TEXTO_ESCOLHER))?.let { escolher ->
        escolher.click()
        if (device.wait(Until.hasObject(By.text(TEXTO_BUSCA)), ESPERA_MS) == true) {
            device.waitForIdle()
            // O catálogo municipal compacto vem empacotado, então a busca já é
            // útil na primeira execução, antes de qualquer download.
            device.findObject(By.clazz("android.widget.EditText"))?.let { campo ->
                campo.click()
                campo.text = "10"
                device.waitForIdle()
            }
            device.findObject(By.scrollable(true))?.fling(Direction.DOWN)
            device.waitForIdle()
        }
        voltarAoMapa()
    }

    device.findObject(By.desc(DESC_CONFIGURACOES))?.let { configuracoes ->
        configuracoes.click()
        if (device.wait(Until.hasObject(By.text(TEXTO_CONFIGURACOES)), ESPERA_MS) == true) {
            device.waitForIdle()
            device.findObject(By.scrollable(true))?.fling(Direction.DOWN)
            device.waitForIdle()
        }
        voltarAoMapa()
    }
}

/** Voltar fecha o teclado antes da tela; repete até o mapa reaparecer. */
private fun MacrobenchmarkScope.voltarAoMapa() {
    repeat(2) {
        if (device.hasObject(By.desc(DESC_CONFIGURACOES))) return
        device.pressBack()
        device.waitForIdle()
    }
}
