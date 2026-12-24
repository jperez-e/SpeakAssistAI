plugins {
    alias(libs.plugins.android.library)
}

// El APK para teléfonos solo incluye arm64. Con -PemulatorAbi se compila x86_64 en su lugar, para el emulador.
val abis = if (providers.gradleProperty("emulatorAbi").isPresent) listOf("x86_64") else listOf("arm64-v8a")

android {
    namespace = "com.speakassist.engine"
    compileSdk { version = release(37) }
    ndkVersion = "30.0.16248370"

    defaultConfig {
        minSdk = 31
        consumerProguardFiles("consumer-rules.pro")
        ndk { abiFilters += abis }
        externalNativeBuild {
            cmake {
                // La inferencia sin optimizar es inutilizable: siempre Release, también en depuración.
                arguments += listOf("-DANDROID_STL=c++_shared", "-DCMAKE_BUILD_TYPE=Release", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON")
                // Los plugins de CPU se cargan con dlopen: nadie los enlaza, hay que pedirlos.
                targets += "speakassist"
                targets += if ("x86_64" in abis) listOf("ggml-cpu") else listOf(
                    "ggml-cpu-android_armv8.0_1", "ggml-cpu-android_armv8.2_1", "ggml-cpu-android_armv8.2_2", "ggml-cpu-android_armv8.6_1",
                    // Sin variantes SVE/SME (armv9.x): en núcleos móviles de 128 bits no aportan velocidad y no se han validado en un teléfono.
                )
            }
        }
    }
    buildFeatures { aidl = true }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "4.1.2" } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core"))
    implementation(libs.kotlinx.coroutines.android)
}

// Una sola variante: el código nativo es idéntico en depuración y release, y compilarlo dos veces cuesta minutos.
androidComponents {
    beforeVariants(selector().withBuildType("debug")) { it.enable = false }
}
