plugins {
    id("com.android.application")
}

android {
    namespace = "com.example.posturetosleep"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.posturetosleep"
        minSdk = 31
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
}
