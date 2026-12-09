plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Stessa chiave di Offtrack (secret GitHub): ogni release ha la stessa firma e l'aggiornamento in-app funziona.
val keystorePath: String? = System.getenv("BADA_KEYSTORE")

android {
    namespace = "app.bada.rapstudio"
    compileSdk = 36
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "app.bada.rapstudio"
        minSdk = 26
        targetSdk = 36
        // Numero di run del workflow "Rap Studio": ogni build su main è più nuova della precedente.
        val run = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = run
        versionName = "1.0.$run"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        externalNativeBuild { cmake { cppFlags += "-std=c++17" ; arguments += "-DANDROID_STL=c++_shared" } }
    }

    // Due app dallo stesso codice: Rap Studio (tutto) e FreeMusic (solo la musica, icona e nome suoi).
    flavorDimensions += "app"
    productFlavors {
        create("studio") {
            dimension = "app"
            buildConfigField("boolean", "MUSIC_ONLY", "false")
            buildConfigField("String", "APK_NAME", "\"rapstudio.apk\"")
        }
        create("freemusic") {
            dimension = "app"
            applicationId = "app.bada.freemusic"
            buildConfigField("boolean", "MUSIC_ONLY", "true")
            buildConfigField("String", "APK_NAME", "\"freemusic.apk\"")
        }
    }

    signingConfigs {
        if (keystorePath != null) {
            create("bada") {
                storeFile = file(keystorePath)
                storeType = "pkcs12"
                storePassword = System.getenv("BADA_KEYSTORE_PASSWORD")
                keyAlias = "bada"
                keyPassword = System.getenv("BADA_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("bada") ?: signingConfigs.getByName("debug")
        }
    }

    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }

    buildFeatures { buildConfig = true; compose = true; prefab = true }

    compileOptions {
        // NewPipeExtractor usa API java.time/stream: il desugaring le rende disponibili sui telefoni vecchi
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging { resources { excludes += setOf("META-INF/*.md", "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/DEPENDENCIES") } }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    implementation("com.google.oboe:oboe:1.9.3")
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // MusicaLibera: player con notifica e schermata di blocco, copertine
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-session:1.8.0")
    implementation("io.coil-kt.coil3:coil-compose:3.3.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.3.0")

    val bom = platform("androidx.compose:compose-bom:2025.12.01")
    implementation(bom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    // test sull'emulatore (AppFlowTest)
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0") // org.json vero nei test JVM (quello di Android è solo uno stub)
}
