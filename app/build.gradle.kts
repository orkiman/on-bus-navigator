plugins {
    id("com.android.application")
    kotlin("android")
}
android {
    namespace = "dev.onbus.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.onbus.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0-demo"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }
dependencies { implementation(project(":core")) }
