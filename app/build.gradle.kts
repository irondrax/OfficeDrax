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

    // Signaturschluessel: in der CI aus den Repository-Secrets (OFFICEDRAX_KEYSTORE_*), lokal
    // optional unter keystore/officedrax.jks (nicht im Repository!). Ohne Schluessel wird mit dem
    // Debug-Schluessel signiert – solche APKs lassen sich nicht als Update installieren.
    val releaseKeystore = file(System.getenv("OFFICEDRAX_KEYSTORE") ?: "../keystore/officedrax.jks")
    val hasReleaseKey = releaseKeystore.exists()

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = System.getenv("OFFICEDRAX_KEYSTORE_PASSWORD")?.takeIf { it.isNotEmpty() } ?: "officedrax"
                keyAlias = System.getenv("OFFICEDRAX_KEY_ALIAS")?.takeIf { it.isNotEmpty() } ?: "officedrax"
                keyPassword = System.getenv("OFFICEDRAX_KEY_PASSWORD")?.takeIf { it.isNotEmpty() } ?: "officedrax"
            }
        }
    }

    buildTypes {
        val signing = if (hasReleaseKey) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        release {
            isMinifyEnabled = false
            signingConfig = signing
        }
        debug {
            signingConfig = signing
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

    testOptions {
        unitTests.isReturnDefaultValues = true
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

    // Unit-Tests (JVM, ohne Emulator): org.json ersetzt die leeren Android-Platzhalter
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
