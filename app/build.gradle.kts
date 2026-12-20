plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "ro.radioiot.control"
    compileSdk = 35
    defaultConfig { applicationId = "ro.radioiot.control"; minSdk = 26; targetSdk = 35; versionCode = 13; versionName = "0.12.0"; testInstrumentationRunner = "ro.radioiot.control.SmokeInstrumentation" }
    buildTypes {
        create("preview") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".preview12"
            matchingFallbacks += listOf("debug")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}

