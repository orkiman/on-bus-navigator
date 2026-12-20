plugins {
    id("com.android.application")
    kotlin("android")
}
android {
    namespace = "dev.onbus.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.onbus.app.pilot"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "0.3.0-kfar-saba-pilot"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }
dependencies { implementation(project(":core")) }
