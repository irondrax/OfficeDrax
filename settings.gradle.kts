pluginManagement {
    repositories {
        google()
        // Googles Spiegel von Maven Central zuerst: Das Original weist CI-Server zeitweise ab (HTTP 429)
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        // sherpa-onnx (Vorlesen) gibt es nur als Datei im GitHub-Release
        ivy {
            url = uri("https://github.com/k2-fsa/sherpa-onnx/releases/download")
            patternLayout { artifact("v[revision]/[module]-[revision].[ext]") }
            metadataSources { artifact() }
            content { includeGroup("com.k2fsa.sherpa") }
        }
    }
}

rootProject.name = "OfficeDrax"
include(":app")
