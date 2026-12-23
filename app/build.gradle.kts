plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.hakemgozu.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.hakemgozu.app"
        minSdk = 29
        targetSdk = 36
        versionCode = 7
        versionName = "2.2"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    buildTypes {
        release {
            // Elden kurulum için debug anahtarıyla imzalı; Play Store'a çıkarken kendi anahtarını koy.
            signingConfig = signingConfigs.getByName("debug")
            isMinifyEnabled = true; isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "keep.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true }
    androidResources { noCompress += "tflite" }
    lint { checkReleaseBuilds = false }
    testOptions { unitTests.isReturnDefaultValues = true; unitTests.all { it.testLogging.showStandardStreams = true } }
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

dependencies {
    val camerax = "1.5.2"
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation(platform("androidx.compose:compose-bom:2025.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("com.google.ai.edge.litert:litert:2.2.0")
    testImplementation("junit:junit:4.13.2")
}
