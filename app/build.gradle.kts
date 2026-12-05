plugins { id("com.android.application") }
android {
    namespace = "ch.lkmc.shutterweave"
    compileSdk = 36
    ndkVersion = "28.2.13676358"
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    defaultConfig {
        applicationId = "ch.lkmc.shutterweave"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
}
dependencies { implementation(project(":core")) }
