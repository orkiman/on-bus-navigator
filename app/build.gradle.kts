plugins { id("com.android.application"); kotlin("android") }
android {
    namespace = "dev.onbus.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.onbus.app.pilot.recovered"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.8.0-recovered-offline"
        manifestPlaceholders["pilotLabel"] = "בדרך - שחזור בדיקה"
        buildConfigField("boolean", "INTEGRATED_PREFLIGHT", "true")
    }
    buildFeatures { buildConfig = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":core"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.15.1")
}
