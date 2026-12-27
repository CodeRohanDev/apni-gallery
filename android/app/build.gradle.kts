import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keys = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

// The family's server: apiUrl in local.properties (not in git). Local testing: -PapiUrl=http://localhost:8787 with `adb reverse tcp:8787 tcp:8787`
val apiUrl = providers.gradleProperty("apiUrl").orNull
    ?: Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }.getProperty("apiUrl")
    ?: error("Add your server to android/local.properties: apiUrl=https://apni-gallery.YOUR-NAME.workers.dev")

android {
    namespace = "com.apnigallery.app"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "com.apnigallery.app"
        minSdk = 30 // Android 11: system trash and favourites
        targetSdk = 36
        versionCode = 13
        versionName = "5.2.1"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") } // real phones only
        buildConfigField("String", "API_URL", "\"$apiUrl\"")
    }
    packaging { jniLibs.useLegacyPackaging = true } // smaller APK to pass around
    buildFeatures { compose = true; buildConfig = true }
    signingConfigs {
        if (!keys.isEmpty) create("release") {
            storeFile = rootProject.file(keys.getProperty("file"))
            storePassword = keys.getProperty("password")
            keyAlias = keys.getProperty("alias")
            keyPassword = keys.getProperty("password")
        }
    }
    buildTypes {
        debug { applicationIdSuffix = ".debug" } // installs beside the real app
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "keep.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("androidx.media3:media3-exoplayer:1.11.2")
    implementation("androidx.media3:media3-datasource-okhttp:1.11.2")
    implementation("androidx.media3:media3-transformer:1.11.2")
    implementation("androidx.media3:media3-effect:1.11.2")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    implementation("com.google.firebase:firebase-messaging:26.0.3")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("io.coil-kt.coil3:coil-compose:3.7.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.7.0")
    implementation("io.coil-kt.coil3:coil-gif:3.7.0")
    testImplementation("junit:junit:4.13.2")
}
