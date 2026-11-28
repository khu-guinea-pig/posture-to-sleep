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
    // 3D 자세 안내(ui/guide) 렌더링. 1.76 이상은 Kotlin 표준 라이브러리 2.4를 요구해 이 프로젝트에서 빌드되지 않는다.
    implementation("com.google.android.filament:filament-android:1.75.1")
    implementation("com.google.android.filament:gltfio-android:1.75.1")
}
