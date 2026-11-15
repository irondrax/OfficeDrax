import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val ciVersionCode = (System.getenv("OFFICEDRAX_VERSION_CODE") ?: "1").toInt()

android {
    namespace = "de.irondrax.officedrax"
    compileSdk = 36

    defaultConfig {
        applicationId = "de.irondrax.officedrax"
        minSdk = 26
        targetSdk = 36
        versionCode = ciVersionCode
        versionName = "1.0.$ciVersionCode"
    }

    signingConfigs {
        create("release") {
            // Eigener Schluessel per GitHub-Secrets moeglich, sonst der mitgelieferte.
            storeFile = file(System.getenv("OFFICEDRAX_KEYSTORE") ?: "../keystore/officedrax.jks")
            storePassword = System.getenv("OFFICEDRAX_KEYSTORE_PASSWORD") ?: "officedrax"
            keyAlias = System.getenv("OFFICEDRAX_KEY_ALIAS") ?: "officedrax"
            keyPassword = System.getenv("OFFICEDRAX_KEY_PASSWORD") ?: "officedrax"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
        debug {
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        // Standardmuster ohne "<dir>_*" und ".*": die Editor-Engine enthaelt solche Pfade.
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:!CVS:!thumbs.db:!picasa.ini:!*~"
    }

    buildFeatures {
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.1")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
}
