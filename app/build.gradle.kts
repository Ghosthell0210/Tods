plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.todusvpn.client"
    compileSdk = 34

    val appVersionCode = System.getenv("APP_VERSION_CODE")?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: 1
    val appVersionName = System.getenv("APP_VERSION_NAME")?.trim()?.takeIf { it.isNotEmpty() } ?: "1.0.0"

    defaultConfig {
        applicationId = "com.todusvpn.client"
        minSdk = 29
        targetSdk = 34
        versionCode = appVersionCode
        versionName = appVersionName
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    val keystorePath = System.getenv("KEYSTORE_PATH").orEmpty().trim()
    val keystorePassword = System.getenv("KEYSTORE_PASSWORD").orEmpty()
    val releaseKeyAlias = System.getenv("KEY_ALIAS").orEmpty()
    val releaseKeyPassword = System.getenv("KEY_PASSWORD").orEmpty()
    val hasReleaseSigning = keystorePath.isNotEmpty() &&
        file(keystorePath).isFile &&
        keystorePassword.isNotEmpty() &&
        releaseKeyAlias.isNotEmpty() &&
        releaseKeyPassword.isNotEmpty()

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = keystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            if (!hasReleaseSigning) {
                throw GradleException("Firma Release obligatoria: faltan variables del keystore. Configura los GitHub Secrets ANDROID_* requeridos.")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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

dependencies {
    implementation(files("libs/hev-socks5-tunnel.aar"))
    implementation("io.getstream:stream-webrtc-android:1.3.10")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
}
