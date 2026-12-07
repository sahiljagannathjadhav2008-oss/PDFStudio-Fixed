pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Build-time only (Tesseract4Android is published through JitPack). The app itself never touches the network.
        maven { url = uri("https://jitpack.io") }
    }
}
rootProject.name = "PDFStudio"
include(":engine", ":app")
