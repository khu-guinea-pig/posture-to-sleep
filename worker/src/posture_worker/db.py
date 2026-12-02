"""Postgres 접근: 대상 조회, 샘플 조회, 워커 전용 RPC 호출.

PostgREST를 거치지 않고 psycopg로 직접 연결한다(docs/data-contract.md §7.2).
RPC 시그니처의 기준은 supabase/migrations/20261128072336_analysis_lifecycle_rpcs.sql이다.
"""

from datetime import timedelta
from uuid import UUID

import numpy as np
import psycopg
from psycopg.types.json import Jsonb

from posture_worker.clustering import Candidate, Schedule

FETCH_ROWS = 10_000
MAX_ATTEMPTS = 3
# 측정 종료 직전 이 구간(목·금·토 밤)의 샘플만 군집화한다. 시작 요일과 무관하게 참여자마다 같은 세 밤을 쓴다.
ANALYSIS_WINDOW = timedelta(hours=72)


def connect(dsn: str) -> psycopg.Connection:
    """Supavisor session pooler에 autocommit으로 연결한다.

    서버 측 커서를 써야 하므로 transaction pooler(6543)가 아니라 session
    pooler(5432)의 접속 문자열을 받는다. RPC는 함수 하나가 한 트랜잭션이므로
    autocommit으로 충분하고, 샘플 조회만 명시적 트랜잭션을 연다.
    """
    return psycopg.connect(dsn, autocommit=True)


def find_targets(conn: psycopg.Connection) -> list[str]:
    """분석을 시도할 참여자 ID 목록 (docs/architecture.md §4-3, §5.1).

    - MEASURING이고 MEASUREMENT_UPLOAD_COMPLETED가 있는 참여자
    - ANALYZING인 참여자 (이전 실행이 중단된 경우)
    - FAILED이고 누적 시도가 3회 미만인 참여자

    최종 판정은 `start_analysis`가 다시 하므로 여기 조건이 조금 넓어도 안전하다.
    """
    rows = conn.execute(
        """
        select p.participant_id
          from public.participants p
         where (p.experiment_phase = 'MEASURING'
                and exists (select 1
                              from public.intervention_events e
                             where e.participant_id = p.participant_id
                               and e.event_type = 'MEASUREMENT_UPLOAD_COMPLETED'))
            or p.experiment_phase = 'ANALYZING'
            or (p.experiment_phase = 'FAILED'
                and (select count(*)
                       from public.analysis_attempts a
                      where a.participant_id = p.participant_id) < %s)
         order by p.participant_id
        """,
        (MAX_ATTEMPTS,),
    ).fetchall()
    return [r[0] for r in rows]


def start_analysis(conn: psycopg.Connection, participant_id: str) -> UUID | None:
    """새 시도를 열고 attempt_id를 반환한다. 재시도 한도에 도달했으면 None.

    Raises:
        psycopg.Error: 참여자 없음, 이미 INTERVENING, 업로드 완료 이벤트 없음.
    """
    return conn.execute("select public.start_analysis(%s)", (participant_id,)).fetchone()[0]


def load_samples(conn: psycopg.Connection, participant_id: str) -> tuple[np.ndarray, np.ndarray]:
    """참여자의 분석 구간 측정 샘플 중 침대 안 샘플을 numpy 배열로 읽는다.

    분석 구간은 `[measurement_ended_at - ANALYSIS_WINDOW, measurement_ended_at)`다. 종료 시각은
    MEASUREMENT_UPLOAD_COMPLETED 이벤트 payload에서 읽는다(앱이 일요일 12:00 KST로 정한다). 이벤트가 없거나
    payload에 종료 시각이 없으면 빈 배열을 돌려준다.

    Returns:
        (occurred_at, gravity)
            occurred_at: shape (n,) UTC 기준 datetime64[ms] 배열(시간대 정보 없음), 시간순
            gravity: shape (n, 3) float64 배열, 열 순서는 x, y, z

    `fetchall()` 대신 서버 측 커서로 FETCH_ROWS씩 받아 배열에 채운다.
    시각은 epoch 밀리초로 받아 Python datetime 변환을 건너뛴다.
    """
    times: list[np.ndarray] = []
    gravs: list[np.ndarray] = []
    with conn.transaction(), conn.cursor(name="load_samples") as cur:
        cur.execute(
            """
            with measurement as (
                select (e.payload ->> 'measurement_ended_at')::timestamptz as ended_at
                  from public.intervention_events e
                 where e.participant_id = %(pid)s
                   and e.event_type = 'MEASUREMENT_UPLOAD_COMPLETED'
                 order by e.occurred_at desc
                 limit 1
            )
            select (extract(epoch from s.occurred_at) * 1000)::bigint,
                   s.gravity_x, s.gravity_y, s.gravity_z
              from public.sensor_samples s, measurement m
             where s.participant_id = %(pid)s
               and s.collection_phase = 'MEASURING'
               and s.bed_state = 'IN_BED'
               and s.occurred_at >= m.ended_at - %(window)s
               and s.occurred_at < m.ended_at
             order by s.occurred_at
            """,
            {"pid": participant_id, "window": ANALYSIS_WINDOW},
        )
        while rows := cur.fetchmany(FETCH_ROWS):
            a = np.asarray(rows, dtype=np.float64)
            times.append(a[:, 0].astype(np.int64))
            gravs.append(a[:, 1:4])
    if not times:
        return np.array([], dtype="datetime64[ms]"), np.empty((0, 3))
    return np.concatenate(times).astype("datetime64[ms]"), np.concatenate(gravs)


def load_schedules(conn: psycopg.Connection, participant_id: str) -> list[Schedule]:
    """수면 일정 이력을 effective_from 오름차순으로 읽는다. 군집화의 밤 단위 구분에 쓴다.

    participant_schedule_history는 participants의 등록·일정 변경 트리거가 채우므로 참여자마다 한 행 이상 있다.
    """
    rows = conn.execute(
        """
        select extract(epoch from effective_from)::bigint, target_bedtime, wake_time
          from public.participant_schedule_history
         where participant_id = %s
         order by effective_from
        """,
        (participant_id,),
    ).fetchall()
    return [Schedule(np.datetime64(epoch, "s"), bed, wake) for epoch, bed, wake in rows]


def complete_analysis(
    conn: psycopg.Connection,
    participant_id: str,
    attempt_id: UUID,
    analysis_version: str,
    candidates: list[Candidate],
) -> None:
    """후보 저장과 INTERVENING 전환을 한 트랜잭션으로 끝낸다. 빈 목록은 RPC가 거부한다."""
    payload = [
        {
            "representative_gravity_x": c.representative_gravity_x,
            "representative_gravity_y": c.representative_gravity_y,
            "representative_gravity_z": c.representative_gravity_z,
            "frequency": c.frequency,
            "last_observed_on": c.last_observed_on.isoformat(),
        }
        for c in candidates
    ]
    conn.execute(
        "select public.complete_analysis(%s, %s, %s, %s)",
        (participant_id, attempt_id, analysis_version, Jsonb(payload)),
    )


def fail_analysis(
    conn: psycopg.Connection,
    participant_id: str,
    attempt_id: UUID,
    error_code: str,
    error_summary: str,
    analysis_version: str,
) -> None:
    """시도를 FAILED로 마감한다. 재시도 여부는 다음 실행의 `start_analysis`가 판단한다."""
    conn.execute(
        "select public.fail_analysis(%s, %s, %s, %s, %s)",
        (participant_id, attempt_id, error_code, error_summary, analysis_version),
    )
