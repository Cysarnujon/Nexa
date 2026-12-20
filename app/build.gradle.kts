plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jlleitschuh.gradle.ktlint")
}

android {
    namespace = "com.nexus.nexa"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nexus.nexa"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        // O APK entrega só as arquiteturas ARM dos celulares.
        ndk {
            abiFilters.addAll(listOf("arm64-v8a", "armeabi-v7a"))
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    sourceSets {
        main {
            // sherpa-onnx (detetor de palavra-chave local, offline): o classes.jar
            // é injetado pelo CI/workflow em app/libs/ e os .so em jniLibs/.
            java {
                srcDirs("src/main/java")
            }
            jniLibs.srcDirs("src/main/jniLibs")
            assets.srcDirs("src/main/assets")
            resources.srcDirs("src/main/resources")
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1,LICENSE}"
        }
    }

    testOptions {
        unitTests {
            includeNonTestedClasses = false
        }
        unitTests.all {
            testLogging {
                events("failed", "passed", "skipped")
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
            }
        }
    }
}

ktlint {
    // Ignora arquivos gerados ou de terceiros injetados.
    ignore.set(listOf("**/build/**", "**/generated/**"))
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
