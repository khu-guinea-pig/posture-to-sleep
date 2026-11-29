package com.example.posturetosleep.data

import java.io.IOException

/**
 * [ExperimentApi] 호출 실패. 업로드 쪽은 어떤 하위 타입이든 "배치 전체가 적재되지 않았다"고 보고 같은 UUID로
 * 다시 보낸다. 요청 본문(위치·값)은 메시지에 넣지 않는다.
 */
sealed class ExperimentApiException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** 서버가 4xx·5xx로 응답했다. [code]는 응답 본문의 PostgREST 오류 코드(예: `23505`)이며 없으면 null이다. */
class ApiException(val statusCode: Int, val code: String?) :
    ExperimentApiException("HTTP $statusCode" + (code?.let { " code=$it" } ?: "")) {
    val isClientError: Boolean get() = statusCode in 400..499
    val isServerError: Boolean get() = statusCode in 500..599
}

/** 연결 실패·타임아웃 등 응답을 받지 못했다. 서버에 적재됐는지 알 수 없으므로 재전송은 멱등해야 한다. */
class NetworkException(val isTimeout: Boolean, cause: IOException) :
    ExperimentApiException(if (isTimeout) "network timeout" else "network error: ${cause.javaClass.simpleName}", cause)

/** 2xx 응답인데 본문을 계약대로 읽을 수 없다. */
class ResponseFormatException(cause: Throwable? = null) :
    ExperimentApiException("unexpected response body", cause)

/** 단계 조회 대상 참여자 행이 서버에 없다. */
class ParticipantNotFoundException : ExperimentApiException("participant not found")

/** 서버 주소·키가 주입되지 않아 호출할 수 없다. 호출 쪽은 서버 연동을 건너뛴다. */
class ApiNotConfiguredException : ExperimentApiException("Supabase URL/key not configured")
