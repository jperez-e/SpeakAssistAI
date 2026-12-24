import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Firma de producción opcional y fuera del repositorio: ver docs/DISTRIBUCION.md.
val signingFile = rootProject.file("keystore.properties")

android {
    namespace = "com.speakassist.ai"
    compileSdk { version = release(37) }
    // Necesario para eliminar los símbolos de depuración de las bibliotecas nativas.
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "com.speakassist.ai"
        minSdk = 31
        targetSdk = 37
        versionCode = 3
        versionName = "0.1.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += if (providers.gradleProperty("emulatorAbi").isPresent) "x86_64" else "arm64-v8a" }
    }

    signingConfigs {
        if (signingFile.exists()) create("production") {
            val p = Properties().apply { signingFile.inputStream().use { load(it) } }
            storeFile = rootProject.file(p.getProperty("storeFile"))
            storePassword = p.getProperty("storePassword")
            keyAlias = p.getProperty("keyAlias")
            keyPassword = p.getProperty("keyPassword")
        }
    }

    buildTypes {
        debug { matchingFallbacks += "release" }
        release {
            optimization { enable = true }
            proguardFiles("proguard-rules.pro")
            signingConfig = signingConfigs.findByName("production")
        }
        // APK de prueba instalable: optimizado como release, firmado con la clave de depuración local.
        create("preview") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            versionNameSuffix = "-preview"
            matchingFallbacks += "release"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    // ggml localiza sus variantes de CPU en nativeLibraryDir, así que deben extraerse al instalar.
    packaging {
        jniLibs {
            useLegacyPackaging = true
            // CMake conserva salidas de compilaciones anteriores: la exclusión garantiza que SVE/SME no llegue al APK.
            excludes += "**/libggml-cpu-android_armv9*.so"
        }
    }
    testOptions { animationsDisabled = true }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":engine"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
