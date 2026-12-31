import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
// Signaturschlüssel: nie im Repo. Lokal aus keystore.properties, bei GitHub Actions aus den Secrets.
val signing = Properties().apply { rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
val keyFile: String? = System.getenv("DARTCAM_KEYSTORE") ?: signing.getProperty("storeFile")
val keyPassword_: String? = System.getenv("DARTCAM_KEYSTORE_PASSWORD") ?: signing.getProperty("storePassword")

android {
    namespace = "de.dartcam.app"
    compileSdk = 35
    defaultConfig { applicationId = "de.dartcam.app"; minSdk = 26; targetSdk = 35; versionCode = 4; versionName = "1.3"
        buildConfigField("String", "UPDATE_REPO", "\"${providers.gradleProperty("dartcam.updateRepo").getOrElse("")}\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs { if (keyFile != null && keyPassword_ != null) create("private") { storeFile = file(keyFile); storePassword = keyPassword_; keyAlias = "dartcam"; keyPassword = keyPassword_ } }
    buildTypes { release { isMinifyEnabled = false; signingConfig = signingConfigs.findByName("private") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    // Die Beispiel-Caller liegen im Projektordner "caller" und werden in die App gepackt.
    sourceSets["main"].assets.srcDir(rootProject.file("caller"))
    testOptions { unitTests { isIncludeAndroidResources = true; all { it.maxHeapSize = "2g"; it.systemProperty("shots", rootProject.file("docs/bilder").path); for (k in listOf("robolectric.dependency.repo.url", "realBoard")) System.getProperty(k)?.let { v -> it.systemProperty(k, v) } } } }
}
dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    val camerax = "1.4.1"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
