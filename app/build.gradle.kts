plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
    namespace = "ro.radioiot.control"
    compileSdk = 35
    defaultConfig { applicationId = "ro.radioiot.control"; minSdk = 26; targetSdk = 35; versionCode = 83; versionName = "0.77.0"; testInstrumentationRunner = "ro.radioiot.control.SmokeInstrumentation" }
    buildTypes {
        create("preview") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".preview12"
            matchingFallbacks += listOf("debug")
        }
    }
    sourceSets.getByName("test").java.srcDir(rootProject.file("tests"))
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}


dependencies {
    // Coverage simulator, vendored sources: propagation/README.md.
    implementation(project(":propagation-runtime"))
    // Reads and creates QR and bar codes on the phone (Apache-2.0).
    implementation("com.google.zxing:core:3.5.3")
    // SSH client for the network test of the owner's boards (BSD-3-Clause, with JZlib BSD and jBCrypt ISC parts).
    implementation("com.github.mwiede:jsch:2.28.10")
    androidTestImplementation(project(":itm-native"))
    testImplementation("junit:junit:4.13.2")
    // Android provides org.json at runtime; on a host JVM use the real implementation.
    testImplementation("org.json:json:20240303")
}
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    workingDir(rootProject.projectDir)
}
