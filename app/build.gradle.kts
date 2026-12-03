plugins { id("com.android.application") }
android {
    namespace = "org.shutterweave"
    compileSdk = 36
    defaultConfig { applicationId = "org.shutterweave"; minSdk = 29; targetSdk = 36; versionCode = 1; versionName = "0.1" }
}
dependencies { implementation(project(":core")) }
