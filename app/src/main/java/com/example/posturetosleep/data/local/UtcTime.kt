package com.example.posturetosleep.data.local

import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * 로컬 DB와 업로드에 쓰는 시각 문자열 규칙.
 *
 * 항상 UTC, 밀리초 3자리 고정(`2026-11-27T16:00:00.000Z`)으로 만든다. 자릿수가 고정되어야
 * 문자열 정렬이 시간순과 일치한다.
 */
object UtcTime {
    private val FORMAT: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

    fun format(instant: Instant): String = FORMAT.format(instant)

    fun now(): String = format(Instant.now())

    /** `Z` 또는 `+00:00` 같은 오프셋이 붙은 ISO 8601 문자열을 읽는다. 서버 응답 비교에 쓴다. */
    fun parse(text: String): Instant = OffsetDateTime.parse(text).toInstant()
}
