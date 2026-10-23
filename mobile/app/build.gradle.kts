import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

fun loadProperties(name: String): Properties? =
    rootProject.file(name).takeIf { it.exists() }
        ?.inputStream()?.use { Properties().apply { load(it) } }

val localProperties = loadProperties("local.properties")

// URL da API no build de debug: -PapiBaseUrl=..., ou apiBaseUrl no local.properties (que não vai para o git).
// O padrão é o localhost do celular, que só funciona com `adb reverse tcp:8080 tcp:8080`.
val debugApiBaseUrl: String = (findProperty("apiBaseUrl") as String?)
    ?: localProperties?.getProperty("apiBaseUrl")
    ?: "http://localhost:8080/api/v1/"

// URL da API publicada (HTTPS), usada no build de release: -PreleaseApiBaseUrl=..., ou releaseApiBaseUrl
// no local.properties. É separada da de debug para um IP de rede local nunca ir parar no release.
val releaseApiBaseUrl: String? = (findProperty("releaseApiBaseUrl") as String?)
    ?: localProperties?.getProperty("releaseApiBaseUrl")

// Assinatura do release: mobile/keystore.properties (fora do git) com storeFile, storePassword, keyAlias
// e keyPassword. Sem o arquivo, o release sai sem assinatura.
val keystoreProperties = loadProperties("keystore.properties")

android {
    namespace = "com.matheusantiquera.gardenmanager"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.matheusantiquera.gardenmanager"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    signingConfigs {
        if (keystoreProperties != null) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("String", "API_BASE_URL", "\"$debugApiBaseUrl\"")
        }
        release {
            buildConfigField("String", "API_BASE_URL", "\"${releaseApiBaseUrl.orEmpty()}\"")
            isMinifyEnabled = false
            if (keystoreProperties != null) {
                signingConfig = signingConfigs.getByName("release")
            }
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

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// Falha o build de release sem a URL publicada, em vez de gerar um APK que não alcança a API.
tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    doFirst {
        require(releaseApiBaseUrl?.startsWith("https://") == true) {
            "Defina releaseApiBaseUrl (https://...) no local.properties ou com -PreleaseApiBaseUrl=..."
        }
    }
}

dependencies {
    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.datastore.preferences)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.kotlinx.serialization)
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.tink.android)

    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.turbine)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
