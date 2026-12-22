plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Firma de release: si el CI aporta un keystore propio (GitHub Secrets) se usa;
// si no, se firma con la clave de depuración para que el APK sea instalable igualmente.
val releaseKeystore: File? = System.getenv("MV_KEYSTORE_FILE")
    ?.takeIf { it.isNotBlank() }
    ?.let { File(it) }
    ?.takeIf { it.isFile }

android {
    namespace = "com.multiventana"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.multiventana"
        minSdk = 26
        targetSdk = 34
        // En GitHub Actions cada ejecución sube el número de versión (permite actualizar encima).
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = System.getenv("MV_VERSION")?.takeIf { it.isNotBlank() } ?: "1.0.8"
        // Solo ARM (todos los móviles actuales): APK mucho más pequeño.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        releaseKeystore?.let { ks ->
            create("release") {
                storeFile = ks
                storePassword = System.getenv("MV_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("MV_KEY_ALIAS")
                keyPassword = System.getenv("MV_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    // Evita fallos por archivos META-INF duplicados entre librerías.
    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
            )
        }
    }

    // El análisis "lintVital" de release no debe impedir generar el APK.
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    // Cliente ADB integrado (GPL-3.0-or-later o Apache-2.0) + TLS 1.3 para la vinculación.
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    implementation("org.conscrypt:conscrypt-android:2.5.3")

    testImplementation("junit:junit:4.13.2")
}
