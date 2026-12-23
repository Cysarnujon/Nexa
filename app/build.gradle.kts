plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.nexus.nexa"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nexus.nexa"
        minSdk = 24
        targetSdk = 35
        versionCode = 2
        versionName = "1.1.0"
        // O APK entrega só as arquiteturas ARM dos celulares.
        ndk {
            abiFilters.addAll(listOf("arm64-v8a", "armeabi-v7a"))
        }
    }


    // Assinatura fixa do padrao dos aplicativos: sem ela, cada build
    // do CI sairia com uma chave debug nova e o Android recusaria
    // instalar a atualizacao por cima. Quem tinha a versao anterior
    // (assinatura debug do CI) precisa desinstalar uma vez.
    signingConfigs {
        create("nexa") {
            val arquivoChave = layout.buildDirectory.file("nexa-assinatura.jks").get().asFile
            if (!arquivoChave.exists()) {
                arquivoChave.parentFile.mkdirs()
                val base64 =
        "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"
                arquivoChave.writeBytes(java.util.Base64.getDecoder().decode(base64))
            }
            storeFile = arquivoChave
            storePassword = "nexapro"
            keyAlias = "nexa"
            keyPassword = "nexapro"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("nexa")
        }
        debug {
            signingConfig = signingConfigs.getByName("nexa")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1,LICENSE}"
        }
    }
}

dependencies {
    // Detetor local da palavra-chave "Nexa" (sherpa-onnx, offline).
    // O classes.jar é baixado pelo workflow de CI e colocado em app/libs/.
    implementation(files("libs/sherpa-onnx-classes.jar"))

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation(files("libs/sherpa-onnx-classes.jar"))
}
