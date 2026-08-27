import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Lê a chave do Google Maps de local.properties (NUNCA comitar a chave).
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val mapsApiKey: String = localProps.getProperty("MAPS_API_KEY") ?: ""
val mapsApiKeyInternal: String = localProps.getProperty("MAPS_API_KEY_INTERNAL") ?: ""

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
        versionCode = 3
        versionName = "1.2.0"

        manifestPlaceholders["MAPS_API_KEY"] = mapsApiKey

        // Feeds abertos oficiais da Prefeitura do Rio — sem chave, sem
        // intermediário: o app fala direto com a origem.
        buildConfigField("String", "SPPO_URL", "\"https://dados.mobilidade.rio/gps/sppo\"")
        buildConfigField("String", "BRT_URL", "\"https://dados.mobilidade.rio/gps/brt\"")
        // GTFS estático oficial (data.rio, item ArcGIS da Prefeitura, ~25 MB, mensal)
        buildConfigField(
            "String", "GTFS_URL",
            "\"https://www.arcgis.com/sharing/rest/content/items/8ffe62ad3b2f42e49814bf941654ea6c/data\""
        )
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
        }
        debug {
            isMinifyEnabled = false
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

tasks.register("verifyReleaseSigningConfigured") {
    doLast {
        check(releaseSigningReady) {
            "Assinatura release ausente: configure RIOBUS_KEYSTORE_FILE, RIOBUS_KEYSTORE_PASSWORD, RIOBUS_KEY_ALIAS e RIOBUS_KEY_PASSWORD"
        }
    }
}

// DSL nova do Kotlin (o kotlinOptions dentro de android{} foi depreciado)
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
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

    implementation(libs.maps.compose)
    implementation(libs.play.services.maps)
    implementation(libs.play.services.location)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
