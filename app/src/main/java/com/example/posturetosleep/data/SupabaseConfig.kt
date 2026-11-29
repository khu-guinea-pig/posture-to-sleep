package com.example.posturetosleep.data

import com.example.posturetosleep.BuildConfig

/**
 * Supabase 호스트(`https://<project-ref>.supabase.co`)와 publishable key. 코드에 박지 않고 빌드 때
 * `BuildConfig`로 주입한다. 둘 중 하나라도 비어 있으면 서버 호출을 건너뛴다. secret/service_role 키는 쓰지 않는다.
 */
data class SupabaseConfig(val baseUrl: String, val publishableKey: String) {
    val isConfigured: Boolean get() = baseUrl.isNotBlank() && publishableKey.isNotBlank()

    companion object {
        fun fromBuildConfig(): SupabaseConfig =
            SupabaseConfig(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_PUBLISHABLE_KEY)
    }
}
