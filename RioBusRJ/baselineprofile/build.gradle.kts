import com.android.build.api.dsl.ManagedVirtualDevice
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.androidx.baselineprofile)
}

android {
    namespace = "br.com.riobusrj.baselineprofile"
    compileSdk {
        version = release(36) { minorApiLevel = 1 }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        // 28 é o piso do Macrobenchmark; o app continua com minSdk 24 — o
        // perfil gerado aqui vale para todo o intervalo de API do app.
        minSdk = 28
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // `google_apis` fornece o Play services exigido pelo Maps SDK; a variante
    // `google_apis_playstore` impediria o acesso root usado pelo Macrobenchmark.
    testOptions.managedDevices.allDevices {
        create<ManagedVirtualDevice>("pixel6Api34") {
            device = "Pixel 6"
            apiLevel = 34
            systemImageSource = "google_apis"
            // Sem isto o AGP avisa que o padrão vai mudar para arm64-v8a na 10.0.
            testedAbi = "x86_64"
        }
    }

    targetProjectPath = ":app"
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

val usarDispositivoGerenciado = providers.gradleProperty("riobus.baseline.gmd")
    .map(String::toBoolean)
    .getOrElse(false)

baselineProfile {
    // Dois caminhos, porque os dois acontecem: aparelho ligado no cabo (o normal
    // no dia a dia) e dispositivo gerenciado (CI, ou máquina sem aparelho).
    // Geração continua sendo tarefa explícita (`:app:generateBaselineProfile`):
    // o padrão do plugin é não gerar durante o build comum, e é o que queremos —
    // exige aparelho e leva minutos.
    useConnectedDevices = !usarDispositivoGerenciado
    if (usarDispositivoGerenciado) managedDevices += "pixel6Api34"
}

dependencies {
    implementation(libs.androidx.junit)
    implementation(libs.androidx.espresso.core)
    implementation(libs.androidx.uiautomator)
    implementation(libs.androidx.benchmark.macro.junit4)
}
