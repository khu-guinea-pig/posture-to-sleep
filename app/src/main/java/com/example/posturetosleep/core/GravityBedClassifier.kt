package com.example.posturetosleep.core

/**
 * 중력 벡터 z축 규칙 + 시간 기준 히스테리시스로 침대 안/밖을 판정한다.
 *
 * 규격(bed_classifier_training 06_app_spec.ipynb, 임계값 근거 08: 침대 안 재현율 우선):
 * - 원판정: 1초 간격 10개 샘플의 z 평균이 [Z_THRESHOLD] 미만이면 IN_BED, 아니면 OUT_OF_BED.
 *   샘플이 10개가 아니거나 z가 유한한 수가 아니면 UNKNOWN.
 * - 침대 안을 침대 밖으로 놓치는 오류(FN)를 더 무겁게 본다. 그래서 FN을 늘리는 y축 조건은 쓰지 않는다(07 참고).
 *   알려진 FP: 폰을 쥐고 팔을 내린 채 서 있는 자세는 IN_BED로 판정된다.
 * - 상태 전환: 현재 상태와 다른 원판정이 [HOLD_MS] 동안 끊기지 않고 이어지면 전환한다.
 * - 시작 직후와 reset 직후에는 UNKNOWN이고, 같은 원판정이 [HOLD_MS] 이어지면 그 상태로 확정한다.
 * - reset: 원판정이 UNKNOWN이거나, 이전 호출과 [MAX_GAP_MS]보다 오래 떨어진 호출.
 *
 * 상태를 가지므로 앱 전체에서 인스턴스 하나만 쓴다. 호출 간격은 자유지만 [MAX_GAP_MS] 이내여야 한다.
 *
 * @param now 단조 증가 시계(ms). 앱에서는 `{ SystemClock.elapsedRealtime() }`를 넘긴다.
 */
class GravityBedClassifier(private val now: () -> Long) : BedClassifier {

    private var state = BedState.UNKNOWN      // 확정된 상태
    private var candidate: BedState? = null   // 전환하려는 상태
    private var candidateSince = 0L           // candidate가 처음 나온 시각
    private var lastCallAt: Long? = null

    override fun classify(samples: List<GravityVector>): BedState {
        val t = now()
        lastCallAt?.let { if (t - it > MAX_GAP_MS) reset() }
        lastCallAt = t

        val raw = rawDecision(samples)
        if (raw == BedState.UNKNOWN) {
            reset()
            return BedState.UNKNOWN
        }
        if (raw == state) {
            candidate = null
            return state
        }
        if (raw != candidate) {
            candidate = raw
            candidateSince = t
        }
        if (t - candidateSince >= HOLD_MS) {
            state = raw
            candidate = null
        }
        return state
    }

    /** 히스테리시스 없이 윈도우 하나만 보고 내리는 원판정. */
    internal fun rawDecision(samples: List<GravityVector>): BedState {
        if (samples.size != WINDOW || samples.any { !it.z.isFinite() }) return BedState.UNKNOWN
        val zMean = samples.sumOf { it.z } / WINDOW
        return if (zMean < Z_THRESHOLD) BedState.IN_BED else BedState.OUT_OF_BED
    }

    private fun reset() {
        state = BedState.UNKNOWN
        candidate = null
    }

    companion object {
        const val VERSION = "rule-z5.0-hold30s-v3"
        const val WINDOW = 10              // 1초 간격 샘플 수
        const val Z_THRESHOLD = 5.0        // m/s², Android TYPE_GRAVITY z축: 평균이 이보다 작으면 IN_BED
        const val HOLD_MS = 30_000L        // 반대 원판정이 이 시간 동안 이어지면 전환
        const val MAX_GAP_MS = 10_000L     // 호출 사이 공백이 이보다 길면 reset
    }
}
