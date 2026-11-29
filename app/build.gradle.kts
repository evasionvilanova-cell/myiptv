plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.xavi.mitv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.xavi.mitv"
        minSdk = 23          // Fire OS 6 en adelante (necesario para el decodificador)
        targetSdk = 34
        // Cada compilación en GitHub sube el número de versión automáticamente
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
    }

    // Firma fija: así cada APK nuevo se instala encima del anterior sin desinstalar
    signingConfigs {
        create("mitv") {
            storeFile = file("mitv.keystore")
            storePassword = "mitv1234"
            keyAlias = "mitv"
            keyPassword = "mitv1234"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("mitv")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    implementation("androidx.media3:media3-exoplayer:1.9.0")
    implementation("androidx.media3:media3-exoplayer-hls:1.9.0")
    implementation("androidx.media3:media3-ui:1.9.0")
    // Decodificador FFmpeg: audio AC3 / E-AC3 / DTS / TrueHD (pistas en español de muchas películas)
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1")

    // Logos y portadas
    implementation("io.coil-kt:coil:2.7.0")
}
