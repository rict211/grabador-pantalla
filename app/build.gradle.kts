plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.grabador.pantalla"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.grabador.pantalla"
        minSdk = 29
        targetSdk = 34
        versionCode = 3
        versionName = "1.2"
    }

    // La llave de publicación NO está en el repositorio. GitHub la entrega desde sus
    // secretos (KEYSTORE_BASE64 y KEYSTORE_PASSWORD) solo mientras compila.
    val releaseStore = System.getenv("RELEASE_STORE_FILE")
    val releasePassword = System.getenv("RELEASE_STORE_PASSWORD")
    val hasReleaseKey = !releaseStore.isNullOrBlank() && !releasePassword.isNullOrBlank()

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = file(releaseStore!!)
                storePassword = releasePassword
                keyAlias = System.getenv("RELEASE_KEY_ALIAS") ?: "grabador"
                keyPassword = releasePassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (hasReleaseKey) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}
