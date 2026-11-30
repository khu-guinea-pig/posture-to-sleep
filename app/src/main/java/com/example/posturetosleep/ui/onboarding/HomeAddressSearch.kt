package com.example.posturetosleep.ui.onboarding

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import android.text.InputType
import android.util.Log
import android.widget.EditText
import android.widget.FrameLayout
import com.example.posturetosleep.ui.design.DesignTokens
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** 주소 검색 결과 하나. 좌표는 기기 안에서만 쓰고 화면·로그에는 [label]만 보인다. */
data class HomeAddressCandidate(val label: String, val latitude: Double, val longitude: Double)

/** 주소로 집 찾기의 순수 규칙(단위 시험 대상). */
object HomeAddressRules {
    const val MAX_RESULTS = 5
    const val MAX_QUERY_LENGTH = 100

    /** 검색어 정리. 비었거나 너무 길면 null. */
    fun normalizeQuery(raw: String): String? {
        val q = raw.trim().replace(Regex("\\s+"), " ")
        return q.takeIf { it.isNotEmpty() && it.length <= MAX_QUERY_LENGTH }
    }

    /**
     * 화면에 보여 줄 주소 이름. 전체 주소 줄이 있으면 그것을, 없으면 이름·도로·동네·시를 순서대로 잇는다.
     * 쓸 것이 없으면 null(목록에서 뺀다).
     */
    fun label(addressLine: String?, parts: List<String?>): String? =
        addressLine?.trim()?.takeIf { it.isNotEmpty() }
            ?: parts.mapNotNull { it?.trim()?.takeIf { s -> s.isNotEmpty() } }.distinct().joinToString(" ").takeIf { it.isNotEmpty() }

    /** 좌표가 유효하고 이름이 있는 결과만, 같은 이름은 하나만 남긴다. */
    fun candidates(raw: List<Triple<String?, Double, Double>>): List<HomeAddressCandidate> =
        raw.mapNotNull { (label, lat, lon) ->
            if (label == null || !lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) null
            else HomeAddressCandidate(label, lat, lon)
        }.distinctBy { it.label }.take(MAX_RESULTS)
}

/**
 * 현재 위치가 아닌 곳을 집으로 정하는 주소 검색(Android 기본 [Geocoder], 지도 SDK·API 키 없음).
 * 주소 입력 → 후보 목록 → 하나 고르면 [onPicked]. 결과는 기기 안에서만 쓴다. 인터넷 연결이 필요하다.
 */
class HomeAddressSearch(
    private val activity: Activity,
    private val launch: (suspend () -> Unit) -> Unit,
    private val toast: (String) -> Unit,
    private val onPicked: (HomeAddressCandidate) -> Unit
) {
    fun open() {
        if (!Geocoder.isPresent()) {
            toast("이 기기에서는 주소 검색을 쓸 수 없어요. '현재 위치를 집으로'를 이용해 주세요.")
            return
        }
        val input = EditText(activity).apply {
            hint = "예: 서울특별시 동대문구 경희대로 26"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
        }
        val box = FrameLayout(activity).apply {
            val p = DesignTokens.dp(activity, 20f)
            setPadding(p, DesignTokens.dp(activity, 8f), p, 0)
            addView(input)
        }
        AlertDialog.Builder(activity)
            .setTitle("주소로 집 찾기")
            .setMessage("도로명·지번 주소나 건물 이름을 입력해 주세요. 위치는 이 기기에만 저장돼요.")
            .setView(box)
            .setPositiveButton("검색") { _, _ -> search(input.text.toString()) }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun search(raw: String) {
        val query = HomeAddressRules.normalizeQuery(raw) ?: run {
            toast("주소를 입력해 주세요.")
            return
        }
        launch {
            val found = try {
                geocode(activity, query)
            } catch (e: Exception) {
                Log.w(TAG, "주소 검색 실패: ${e.javaClass.simpleName}")
                toast("주소를 찾지 못했어요. 인터넷 연결을 확인하고 다시 시도해 주세요.")
                return@launch
            }
            Log.i(TAG, "주소 검색 결과 ${found.size}개") // 검색어·주소·좌표는 남기지 않는다
            if (found.isEmpty()) {
                toast("검색 결과가 없어요. 주소를 더 자세히 입력해 보세요.")
                return@launch
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            AlertDialog.Builder(activity)
                .setTitle("집 위치 선택")
                .setItems(found.map { it.label }.toTypedArray()) { _, i -> onPicked(found[i]) }
                .setNegativeButton("취소", null)
                .show()
        }
    }

    private suspend fun geocode(context: Context, query: String): List<HomeAddressCandidate> {
        val geocoder = Geocoder(context, Locale.KOREA)
        val addresses: List<Address> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            suspendCancellableCoroutine { cont ->
                geocoder.getFromLocationName(query, HomeAddressRules.MAX_RESULTS, object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) { if (cont.isActive) cont.resume(addresses) }
                    override fun onError(errorMessage: String?) {
                        Log.w(TAG, "주소 검색 오류 응답")
                        if (cont.isActive) cont.resume(emptyList())
                    }
                })
            }
        } else {
            withContext(Dispatchers.IO) {
                @Suppress("DEPRECATION")
                geocoder.getFromLocationName(query, HomeAddressRules.MAX_RESULTS).orEmpty()
            }
        }
        return HomeAddressRules.candidates(addresses.map { a ->
            Triple(
                HomeAddressRules.label(
                    a.getAddressLine(0),
                    listOf(a.adminArea, a.locality, a.subLocality, a.thoroughfare, a.subThoroughfare, a.featureName)
                ),
                a.latitude, a.longitude
            )
        })
    }
}

private const val TAG = "PTS-B"
