plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "dev.lhpalma.walkerias"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "dev.lhpalma.walkerias"
        minSdk = 26
        targetSdk = 36
        versionCode = 33
        versionName = "0.12.3"

        // Celulares atuais (arm64) e emulador (x86_64): o APK fica bem menor.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    // Os releases do GitHub são assinados com a mesma chave dos APKs de teste, para o celular
    // aceitar instalar um por cima do outro. No Actions a chave vem do secret
    // WALKERIAS_KEYSTORE_B64; sem ela, vale a chave de debug da máquina.
    signingConfigs {
        getByName("debug") {
            System.getenv("WALKERIAS_KEYSTORE")?.let { path ->
                storeFile = file(path)
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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

    // Testes na JVM: Robolectric dá o Android (JsonReader, SQLite) sem emulador. O teste de
    // migração lê os esquemas exportados do Room dos assets; o Robolectric só enxerga os
    // assets da variante, então eles entram no APK de debug (alguns KB, fora do release).
    sourceSets {
        getByName("debug") {
            assets.directories.add("$projectDir/schemas")
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                // Baixa o android-all do espelho do Google (o Maven Central às vezes devolve 429).
                it.systemProperty(
                    "robolectric.dependency.repo.url",
                    "https://maven-central.storage-download.googleapis.com/maven2/"
                )
                it.testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
            }
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.service)

    implementation(libs.glance.appwidget)
    implementation(libs.work.runtime)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    implementation(libs.datastore.preferences)
    implementation(libs.play.location)
    implementation(libs.coroutines.play)
    implementation(libs.maplibre)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.room.testing)
}
