"""Postgres 접근: 대상 조회, 샘플 조회, 워커 전용 RPC 호출.

PostgREST를 거치지 않고 psycopg로 직접 연결한다(docs/data-contract.md §7.2).
RPC 시그니처의 기준은 supabase/migrations/20261128072336_analysis_lifecycle_rpcs.sql이다.
"""

from datetime import time
from uuid import UUID

import numpy as np
import psycopg
from psycopg.types.json import Jsonb

from posture_worker.clustering import Candidate, Schedule

FETCH_ROWS = 10_000
MAX_ATTEMPTS = 3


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
    """참여자의 측정 샘플 중 침대 안 샘플을 numpy 배열로 읽는다.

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
            select (extract(epoch from occurred_at) * 1000)::bigint,
                   gravity_x, gravity_y, gravity_z
              from public.sensor_samples
             where participant_id = %s
               and collection_phase = 'MEASURING'
               and bed_state = 'IN_BED'
             order by occurred_at
            """,
            (participant_id,),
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

    앱이 일정을 바꿀 때마다 남기는 SCHEDULE_CHANGED 이벤트가 기준이다. 이벤트가 없으면(이 이벤트를
    보내기 전 앱) participants의 현재 일정 하나를 모든 샘플에 쓴다.
    """
    rows = conn.execute(
        """
        select extract(epoch from occurred_at)::bigint,
               payload ->> 'target_bedtime', payload ->> 'wake_time'
          from public.intervention_events
         where participant_id = %s
           and event_type = 'SCHEDULE_CHANGED'
         order by occurred_at
        """,
        (participant_id,),
    ).fetchall()
    if rows:
        return [
            Schedule(np.datetime64(epoch, "s"), time.fromisoformat(bed), time.fromisoformat(wake))
            for epoch, bed, wake in rows
        ]
    row = conn.execute(
        "select target_bedtime, wake_time from public.participants where participant_id = %s",
        (participant_id,),
    ).fetchone()
    return [Schedule(np.datetime64(0, "s"), row[0], row[1])]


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
