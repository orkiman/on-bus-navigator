plugins {
    id("com.android.application")
    kotlin("android")
}
val parallelPilot = providers.gradleProperty("pilotParallelInstall").orNull == "true"

android {
    namespace = "dev.onbus.app"
    compileSdk = 35
    defaultConfig {
        applicationId = if (parallelPilot) "dev.onbus.app.pilot.chooser" else "dev.onbus.app.pilot"
        manifestPlaceholders["pilotLabel"] = if (parallelPilot) "בדרך · בחירת קו" else "בדרך · ניסוי כפר סבא"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "0.4.0-kfar-saba-chooser"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }
dependencies { implementation(project(":core")) }

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.15.1")
}
android { testOptions { unitTests.isIncludeAndroidResources = true } }
