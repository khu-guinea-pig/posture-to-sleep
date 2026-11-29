package com.example.posturetosleep.recording

/**
 * 중력 센서를 쓸 수 없는 이유. 이름은 `SENSOR_UNAVAILABLE` 이벤트의 `reason` 값과 같다
 * (`docs/data-contract.md` 5절).
 *
 * `PERMISSION_REVOKED`(권한 철회)는 만들지 않는다. 중력 센서는 런타임 권한이 필요 없어서 해당하는 경우가 없다.
 */
enum class SensorProblem {
    /** 이 기기에 중력 센서가 없다. */
    UNSUPPORTED,

    /** 센서는 있는데 값을 받지 못한다(리스너 등록 실패, 또는 한동안 값이 오지 않음). */
    READ_ERROR
}

/**
 * 틱마다 중력 센서 상태를 받아 문제가 있는지 알려 준다. Android에 의존하지 않는 순수 로직이다.
 *
 * 센서 값이 연속으로 [staleTicksForReadError]번(기본 10초) 오지 않으면 읽기 실패로 본다. 서비스를 막 시작한
 * 직후나 잠깐 값이 늦는 경우를 문제로 오인하지 않기 위해서다.
 */
class SensorProblemDetector(private val staleTicksForReadError: Int = 10) {
    private var consecutiveStaleTicks = 0

    fun onTick(
        gravitySensorAvailable: Boolean,
        listenerRegistrationFailed: Boolean,
        gravityFresh: Boolean
    ): SensorProblem? {
        if (!gravitySensorAvailable) return SensorProblem.UNSUPPORTED
        if (listenerRegistrationFailed) return SensorProblem.READ_ERROR

        consecutiveStaleTicks = if (gravityFresh) 0 else consecutiveStaleTicks + 1
        return if (consecutiveStaleTicks >= staleTicksForReadError) SensorProblem.READ_ERROR else null
    }
}
