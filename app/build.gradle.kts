plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Firma de release: solo si el workflow entrega un keystore (secretos de GitHub).
val ksPath: String? = System.getenv("KEYSTORE_PATH")

android {
    namespace = "com.lasombrarx.tuningflotante"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.lasombrarx.tuningflotante"
        minSdk = 26
        targetSdk = 35
        // En GitHub cada compilación sube sola el número de versión (Android lo exige para actualizar)
        val run = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = run
        // En una publicación (etiqueta v1.2.3) el workflow entrega VERSION_NAME=1.2.3
        versionName = System.getenv("VERSION_NAME")?.takeIf { it.isNotBlank() } ?: "1.0.$run"
    }

    signingConfigs {
        if (ksPath != null) {
            create("release") {
                storeFile = file(ksPath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (ksPath != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        buildConfig = true
    }
    lint {
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
}
