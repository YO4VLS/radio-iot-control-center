plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "ro.radioiot.control"
    compileSdk = 35
    defaultConfig { applicationId = "ro.radioiot.control"; minSdk = 26; targetSdk = 35; versionCode = 11; versionName = "0.10.0"; testInstrumentationRunner = "ro.radioiot.control.SmokeInstrumentation" }
    buildTypes {
        create("preview") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".preview10"
            matchingFallbacks += listOf("debug")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}

