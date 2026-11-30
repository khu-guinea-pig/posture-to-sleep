plugins {
    id("com.android.application")
    id("com.google.devtools.ksp")
    id("androidx.room")
    id("org.jetbrains.kotlin.plugin.serialization")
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

        // 서버 주소·publishable key는 커밋하지 않고 사용자 수준 gradle.properties 또는 환경 변수에서 읽는다.
        // 없으면 빈 값이 되어 서버 호출을 건너뛴다. secret/service_role 키는 넣지 않는다.
        fun injected(name: String): String {
            val raw = providers.gradleProperty(name).orElse(providers.environmentVariable(name)).orNull.orEmpty()
            return "\"" + raw.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        }
        buildConfigField("String", "SUPABASE_URL", injected("SUPABASE_URL"))
        buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", injected("SUPABASE_PUBLISHABLE_KEY"))
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// Room 스키마 JSON(마이그레이션 검증·자동 마이그레이션용)을 저장소에 커밋한다.
room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // 로컬 DB (Room)
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    // 로컬 설정 저장 (참여자 ID, 취침·기상 시각, 집 좌표)
    implementation("androidx.datastore:datastore-preferences:1.3.0")

    // 백그라운드 동기화 (SyncWorker)
    implementation("androidx.work:work-runtime-ktx:2.12.0")

    // 지오펜스
    implementation("com.google.android.gms:play-services-location:21.4.0")

    // 서버(Supabase REST) 통신
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    // 3D 자세 안내(ui/guide) 렌더링.
    implementation("com.google.android.filament:filament-android:1.75.1")
    implementation("com.google.android.filament:gltfio-android:1.75.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}
