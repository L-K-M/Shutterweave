plugins { id("com.android.application") }
val handsetTest = providers.gradleProperty("shutterweaveHandsetTest").orNull == "true"
android {
    namespace = "ch.lkmc.shutterweave"
    compileSdk = 36
    ndkVersion = "28.2.13676358"
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    defaultConfig {
        applicationId = "ch.lkmc.shutterweave"
        minSdk = 29
        targetSdk = 36
        versionCode = 11
        versionName = "0.1.0"
        manifestPlaceholders["shutterweaveLabel"] = "Shutterweave"
    }
    buildTypes.named("debug") {
        if (handsetTest) {
            applicationIdSuffix = ".handsettest"
            manifestPlaceholders["shutterweaveLabel"] = "Shutterweave Handset Test"
        }
    }
}
dependencies { implementation(project(":core")) }
