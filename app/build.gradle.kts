import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val sherpaVersion = "2.0.4"
val sherpaSha256 = "0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087"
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

        // Native Bibliothek zum Vorlesen (x86_64: Emulator und Chromebooks)
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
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

    // Native Bibliotheken gepackt ausliefern: rund 50 MB weniger Download
    packaging { jniLibs { useLegacyPackaging = true } }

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

    // Dokumente scannen (Google Play-Dienste; Modell und Oberfläche liegen dort)
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0")
    // Passwortgeschützte PDFs lesen und schreiben
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // Vorlesen: Sprachausgabe auf dem Gerät (Release von github.com/k2-fsa/sherpa-onnx, siehe settings.gradle.kts)
    implementation("com.k2fsa.sherpa:sherpa-onnx-static-link-onnxruntime:$sherpaVersion@aar")
    implementation("org.apache.commons:commons-compress:1.21")

    // Unit-Tests (JVM, ohne Emulator): org.json ersetzt die leeren Android-Platzhalter
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

// Die Sprachbibliothek kommt nicht aus einem Maven-Repository mit Signaturen: Prüfsumme festhalten
val checkSherpa by tasks.registering {
    val files = configurations.named("releaseRuntimeClasspath").map { c ->
        c.incoming.artifactView { componentFilter { it is ModuleComponentIdentifier && it.group == "com.k2fsa.sherpa" } }.files
    }
    inputs.files(files)
    val expected = sherpaSha256
    doLast {
        val aar = inputs.files.singleFile
        val md = MessageDigest.getInstance("SHA-256")
        val sum = md.digest(aar.readBytes()).joinToString("") { "%02x".format(it) }
        check(sum == expected) { "Prüfsumme von ${aar.name} stimmt nicht: $sum" }
    }
}
tasks.named("preBuild") { dependsOn(checkSherpa) }
