import java.util.Properties
import org.gradle.api.tasks.testing.Test
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.androidx.baselineprofile)
}

// Lê a chave do Google Maps de local.properties (NUNCA comitar a chave).
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
// Variável de ambiente antes de local.properties: `local.properties` está no
// .gitignore e NÃO existe num checkout limpo, então o CI não tinha por onde
// passar a chave e o AAB de release saía com `android:value=""` — mapa em branco
// para todo mundo, sem um único aviso no build. Ver verifyReleaseMapsKey.
val mapsApiKey: String = providers.environmentVariable("MAPS_API_KEY").orNull
    ?.takeIf { it.isNotBlank() }
    ?: localProps.getProperty("MAPS_API_KEY") ?: ""
val mapsApiKeyInternal: String = localProps.getProperty("MAPS_API_KEY_INTERNAL") ?: ""
// Endereço do seu próprio Worker (pasta cloudflare-worker). Vazio, o app lê ônibus e BRT
// direto da API ITS da Prefeitura, sem GTFS baixado e sem atualização automática.
val workerUrl: String = (
    providers.environmentVariable("RIOBUS_WORKER_URL").orNull?.takeIf { it.isNotBlank() }
        ?: localProps.getProperty("RIOBUS_WORKER_URL") ?: ""
).trim().trimEnd('/')
fun String.buildConfigLiteral(): String = "\"${replace("\\", "\\\\").replace("\"", "\\\"")}\""

val releaseKeystorePath = providers.environmentVariable("RIOBUS_KEYSTORE_FILE").orNull
val releaseKeystorePassword = providers.environmentVariable("RIOBUS_KEYSTORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("RIOBUS_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("RIOBUS_KEY_PASSWORD").orNull
val releaseKeystoreFile = releaseKeystorePath
    ?.takeIf { it.isNotBlank() }
    ?.let(::file)
val releaseSigningReady = listOf(
    releaseKeystorePath,
    releaseKeystorePassword,
    releaseKeyAlias,
    releaseKeyPassword
).all { !it.isNullOrBlank() } && releaseKeystoreFile?.isFile == true

android {
    namespace = "br.com.riobusrj"
    compileSdk {
        version = release(36) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "br.com.riobusrj"
        minSdk = 24
        targetSdk = 36
        versionCode = 32
        versionName = "2.2.4"

        manifestPlaceholders["MAPS_API_KEY"] = mapsApiKey

        // SPPO/BRT são dados abertos oficiais (sem chave).
        // Caminho direto quando o Worker cai. A /gps/sppo e a /gps/brt somem até 30/11/2026.
        buildConfigField("String", "ITS_URL", "\"https://its.mobilidade.rio/v1/geolocalizacao/veiculos\"")
        // Worker agregador próprio (Cloudflare): base única reaproveitada por
        // TODOS os caminhos que passam por ele (como o GTFS abaixo) — nunca
        // duplicar o host em outro literal.
        buildConfigField("String", "WORKER_URL", workerUrl.buildConfigLiteral())
        // GTFS estático do Rio, servido (validado e cacheado) pelo próprio Worker.
        // O item ArcGIS da Prefeitura usado antes passou a responder 403; todo
        // o caminho do GTFS agora é só o Worker, nunca ArcGIS/dados.mobilidade.rio
        // diretamente.
        val gtfsUrl = if (workerUrl.isBlank()) "" else "$workerUrl/gtfs/schedule"
        buildConfigField("String", "GTFS_URL", gtfsUrl.buildConfigLiteral())
        // Autoatualização por APK direto (fora da Play Store): só em release, ver
        // abaixo. Em debug/internal o APK é assinado com a chave de debug, então
        // instalar um APK de release (assinatura diferente) sempre falharia — e
        // pior, tentaria substituir o app de teste pelo de produção.
        buildConfigField("Boolean", "AUTO_UPDATE_ENABLED", "false")
    }

    if (releaseSigningReady) {
        signingConfigs.create("production") {
            storeFile = requireNotNull(releaseKeystoreFile)
            storePassword = requireNotNull(releaseKeystorePassword)
            keyAlias = requireNotNull(releaseKeyAlias)
            keyPassword = requireNotNull(releaseKeyPassword)
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            buildConfigField("Boolean", "AUTO_UPDATE_ENABLED", "true")
            signingConfig = if (releaseSigningReady) {
                signingConfigs.getByName("production")
            } else {
                null
            }
        }
        create("internal") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            manifestPlaceholders["MAPS_API_KEY"] = mapsApiKeyInternal
            applicationIdSuffix = ".internal"
            versionNameSuffix = "-internal"
            matchingFallbacks += listOf("release")
            // initWith(release) herdaria AUTO_UPDATE_ENABLED=true; internal é
            // assinado com a chave de debug, então um APK de release (assinatura
            // de produção) nunca passaria na checagem de certificado do
            // instalador — mas não custa nada deixar explícito e nunca tentar.
            buildConfigField("Boolean", "AUTO_UPDATE_ENABLED", "false")
        }
        debug {
            isMinifyEnabled = false
            buildConfigField("Boolean", "AUTO_UPDATE_ENABLED", "false")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}


/**
 * Ajusta os tipos de build que o plugin do Baseline Profile cria
 * (`nonMinified*` e `benchmark*`, derivados de `release`).
 *
 * Sem isto a geração não roda nesta máquina: eles herdam a assinatura de
 * release, que vem de variáveis de ambiente e normalmente não existe fora do
 * fluxo de publicação — o APK sairia sem assinatura e não instalaria.
 *
 * Passam a se comportar como `internal`, que é exatamente o que são: build de
 * teste, assinado com o certificado de debug, com a chave de Maps de teste e
 * o applicationId com sufixo — assim a geração nunca substitui o app real do
 * aparelho, e o mapa realmente renderiza (a chave de produção é restrita ao
 * SHA-1 de release e seria recusada aqui, deixando o mapa em branco e o
 * perfil sem as classes de renderização do mapa).
 */
androidComponents {
    finalizeDsl { ext ->
        ext.buildTypes
            .filter { it.name.startsWith("nonMinified") || it.name.startsWith("benchmark") }
            .forEach { tipo ->
                tipo.signingConfig = ext.signingConfigs.getByName("debug")
                tipo.applicationIdSuffix = ".internal"
                tipo.manifestPlaceholders["MAPS_API_KEY"] = mapsApiKeyInternal
            }
    }
}

baselineProfile {
    // Um único perfil versionado atende release/internal e deixa o CI comparar
    // sempre o mesmo caminho, sem arquivos específicos de variante.
    mergeIntoMain = true
}
// Os `val` locais são avaliados na CONFIGURAÇÃO e o `doLast` fecha sobre eles,
// não sobre o script. Ler `releaseSigningReady`/`mapsApiKey` direto de dentro do
// `doLast` captura o objeto do script, que o configuration cache não serializa.
tasks.register("verifyReleaseSigningConfigured") {
    val assinaturaPronta = releaseSigningReady
    doLast {
        check(assinaturaPronta) {
            "Assinatura release ausente: configure RIOBUS_KEYSTORE_FILE, RIOBUS_KEYSTORE_PASSWORD, RIOBUS_KEY_ALIAS e RIOBUS_KEY_PASSWORD"
        }
    }
}

/**
 * Falha o release quando a chave do Maps está vazia.
 *
 * O recuo `?: ""` é silencioso de propósito para builds de debug, mas em release
 * ele produzia um artefato assinado, verde no CI, com o mapa morto dentro.
 * `verifyReleaseSigningConfigured` só olhava a assinatura, então nada pegava.
 */
val verifyReleaseMapsKey = tasks.register("verifyReleaseMapsKey") {
    val chavePresente = mapsApiKey.isNotBlank()
    doLast {
        check(chavePresente) {
            "Chave do Maps ausente no build de release: defina MAPS_API_KEY no ambiente " +
                "(secret do CI) ou em local.properties. Sem ela o app instala e abre, " +
                "mas o mapa fica em branco para todos os usuarios."
        }
    }
}

// Amarrado ao artefato, não ao comando: assim não há como publicar sem passar
// pela verificação, mesmo rodando assembleRelease direto.
tasks.matching { it.name == "assembleRelease" || it.name == "bundleRelease" }
    .configureEach { dependsOn(verifyReleaseMapsKey) }

val gtfsTestZip = providers.environmentVariable("RIOBUS_GTFS_TEST_ZIP").orElse("")
tasks.withType<Test>().configureEach {
    inputs.property("RIOBUS_GTFS_TEST_ZIP", gtfsTestZip)
}

// DSL nova do Kotlin (o kotlinOptions dentro de android{} foi depreciado)
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:network"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)
    // Aplica o baseline profile empacotado nas APIs em que o Play nao faz isso.
    implementation(libs.androidx.profileinstaller)

    implementation(libs.maps.compose)
    implementation(libs.play.services.maps)
    implementation(libs.play.services.location)

    baselineProfile(project(":baselineprofile"))

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation("org.mockito:mockito-core:5.18.0")
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
