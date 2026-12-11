plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
val cnnewStorePassword = System.getenv("CNNEW_KEYSTORE_PASSWORD") ?: ""
val cnnewKeyPassword = System.getenv("CNNEW_KEY_PASSWORD") ?: ""
val cnnewKeyAlias = System.getenv("CNNEW_KEY_ALIAS") ?: "cnnew"

android {
    namespace = "com.cnnew.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.cnnew.app.testbuild64.v2"
        minSdk = 23
        targetSdk = 36
        versionCode = 7
        versionName = "1.6-backup-restore"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    signingConfigs {
        create("release") {
            storeFile = file("cnnew-release.jks")
            storePassword = cnnewStorePassword
            keyAlias = cnnewKeyAlias
            keyPassword = cnnewKeyPassword
        }
    }
    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
        }
    }
    buildFeatures { compose = true }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.00"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.9.5")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.datastore:datastore-preferences:1.2.0")
    implementation("androidx.work:work-runtime-ktx:2.11.0")
    implementation("androidx.documentfile:documentfile:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
