"""Postgres 접근: 대상 조회, 샘플 조회, 워커 전용 RPC 호출.

PostgREST를 거치지 않고 psycopg로 직접 연결한다(docs/data-contract.md §7.2).
RPC 시그니처의 기준은 supabase/migrations/20261128072336_analysis_lifecycle_rpcs.sql이다.
"""

from datetime import time
from uuid import UUID

import numpy as np
import psycopg

from posture_worker.clustering import Candidate


def connect(dsn: str) -> psycopg.Connection:
    """Supavisor session pooler에 연결한다.

    서버 측 커서를 써야 하므로 transaction pooler(6543)가 아니라
    session pooler(5432)의 접속 문자열을 받는다.
    RPC는 각자 트랜잭션 안에서 끝나야 하므로 autocommit으로 열거나
    호출마다 commit한다.
    """
    raise NotImplementedError


def find_targets(conn: psycopg.Connection) -> list[str]:
    """분석을 시도할 참여자 ID 목록을 반환한다.

    대상 (docs/architecture.md §4-3, §5.1):
        - experiment_phase = 'MEASURING'이고 intervention_events에
          MEASUREMENT_UPLOAD_COMPLETED가 있는 참여자
        - experiment_phase = 'ANALYZING'인 참여자 (이전 실행이 중단된 경우)
        - experiment_phase = 'FAILED'이고 analysis_attempts 누적 시도가 3회 미만인 참여자

    최종 판정은 `start_analysis`가 다시 하므로, 여기서 조건이 조금 넓어도
    안전하다. 반환 순서는 처리 순서가 된다.
    """
    raise NotImplementedError


def start_analysis(conn: psycopg.Connection, participant_id: str) -> UUID | None:
    """`SELECT public.start_analysis(%s)`를 호출해 새 시도를 연다.

    Returns:
        새 attempt_id. 재시도 한도에 도달했으면 None.

    Raises:
        psycopg.Error: 참여자 없음, 이미 INTERVENING, 업로드 완료 이벤트 없음.
    """
    raise NotImplementedError


def load_samples(conn: psycopg.Connection, participant_id: str) -> tuple[np.ndarray, np.ndarray]:
    """참여자의 측정 샘플을 numpy 배열로 읽는다.

    Returns:
        (occurred_at, gravity)
            occurred_at: shape (n,) UTC 기준 datetime64 배열(시간대 정보 없음).
                psycopg가 돌려주는 tz-aware datetime을 UTC로 바꾼 뒤 tz를 뗀다.
            gravity: shape (n, 3) float64 배열, 열 순서는 x, y, z

    - `collection_phase = 'MEASURING' and bed_state = 'IN_BED'`인 샘플만 읽는다.
      `bed_state`는 `public.bed_state` enum(IN_BED / OUT_OF_BED / UNKNOWN)이며
      NOT NULL이다.
    - `fetchall()`로 한꺼번에 받지 말고 서버 측 커서(itersize)나 COPY로
      스트리밍하면서 배열에 채운다. Pi의 가용 메모리는 약 2GB다.
    """
    raise NotImplementedError


def load_schedule(conn: psycopg.Connection, participant_id: str) -> tuple[time, time]:
    """participants의 (target_bedtime, wake_time)을 읽는다. 군집화의 밤 단위 구분에 쓴다."""
    raise NotImplementedError


def complete_analysis(
    conn: psycopg.Connection,
    participant_id: str,
    attempt_id: UUID,
    analysis_version: str,
    candidates: list[Candidate],
) -> None:
    """`public.complete_analysis`를 호출해 후보 저장과 INTERVENING 전환을 함께 끝낸다.

    `candidates`를 p_candidates jsonb 배열로 직렬화한다. 각 원소의 키는
    representative_gravity_x/y/z, frequency, last_observed_on(YYYY-MM-DD)이다.
    빈 목록은 RPC가 거부하므로 호출 전에 걸러야 한다.
    """
    raise NotImplementedError


def fail_analysis(
    conn: psycopg.Connection,
    participant_id: str,
    attempt_id: UUID,
    error_code: str,
    error_summary: str,
    analysis_version: str,
) -> None:
    """`public.fail_analysis`를 호출해 시도를 FAILED로 마감한다.

    재시도 여부는 다음 실행의 `start_analysis`가 판단하므로 여기서 다루지 않는다.
    error_code 값 목록(예: NO_CANDIDATES, CLUSTERING_ERROR)은 구현하면서 정한다.
    """
    raise NotImplementedError
