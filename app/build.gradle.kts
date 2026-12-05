plugins { id("com.android.application") }
android {
    namespace = "org.shutterweave"
    compileSdk = 36
    ndkVersion = "28.2.13676358"
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    defaultConfig { applicationId = "org.shutterweave"; minSdk = 29; targetSdk = 36; versionCode = 1; versionName = "0.1" }
}
dependencies { implementation(project(":core")) }
