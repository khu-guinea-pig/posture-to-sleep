"""db.py의 SQL·RPC 호출을 실제 Postgres에 마이그레이션을 적용해 검증한다.

TEST_DATABASE_URL(비어 있는 테스트 DB)이 없으면 건너뛴다. 테스트마다 public
스키마를 지우고 supabase/migrations를 다시 적용한다.
"""

import os
from datetime import date, time
from pathlib import Path
from uuid import uuid4

import numpy as np
import psycopg
import pytest
from psycopg.types.json import Jsonb

from posture_worker import db
from posture_worker.clustering import Candidate, Schedule

DSN = os.environ.get("TEST_DATABASE_URL")
pytestmark = pytest.mark.skipif(not DSN, reason="TEST_DATABASE_URL not set")
MIGRATIONS = sorted((Path(__file__).resolve().parents[2] / "supabase" / "migrations").glob("*.sql"))


@pytest.fixture
def conn():
    c = db.connect(DSN)
    c.execute("drop schema if exists public cascade; create schema public")
    for role in ("anon", "authenticated", "service_role"):
        c.execute(f"do $$ begin create role {role} nologin; exception when duplicate_object then null; end $$")
    for f in MIGRATIONS:
        c.execute(f.read_text())
    yield c
    c.close()


def add_participant(c, pid, phase="MEASURING"):
    c.execute("insert into public.participants (participant_id, target_bedtime, wake_time, experiment_phase) "
              "values (%s, '23:00', '07:00', %s)", (pid, phase))


def add_upload_completed(c, pid, ended_at="2026-11-22T03:00:00Z"):
    """ended_at 기본값은 일 12:00 KST. 분석 구간은 그 직전 72시간(목 12:00 KST부터)이다."""
    c.execute("insert into public.intervention_events (event_id, participant_id, event_type, occurred_at, payload) "
              "values (%s, %s, 'MEASUREMENT_UPLOAD_COMPLETED', now(), %s)",
              (uuid4(), pid, Jsonb({"measurement_started_at": "2026-11-17T00:00:00Z", "measurement_ended_at": ended_at})))


def add_sample(c, pid, at, g, bed="IN_BED", phase="MEASURING"):
    c.execute("insert into public.sensor_samples (sample_id, participant_id, occurred_at, gravity_x, gravity_y, "
              "gravity_z, collection_phase, bed_state) values (%s, %s, %s, %s, %s, %s, %s, %s)",
              (uuid4(), pid, at, *g, phase, bed))


def phase_of(c, pid):
    return c.execute("select experiment_phase::text from public.participants where participant_id = %s",
                     (pid,)).fetchone()[0]


def test_find_targets(conn):
    add_participant(conn, "measuring_done"); add_upload_completed(conn, "measuring_done")
    add_participant(conn, "measuring_pending")
    add_participant(conn, "analyzing", "ANALYZING")
    add_participant(conn, "failed_retry", "FAILED")
    add_participant(conn, "failed_exhausted", "FAILED")
    for _ in range(3):
        conn.execute("insert into public.analysis_attempts (participant_id, result) values ('failed_exhausted', 'FAILED')")
    add_participant(conn, "intervening", "INTERVENING")
    assert db.find_targets(conn) == ["analyzing", "failed_retry", "measuring_done"]


def test_load_samples_filters_and_orders(conn):
    add_participant(conn, "p"); add_upload_completed(conn, "p")
    add_sample(conn, "p", "2026-11-20T14:00:02Z", (0, 0, 9.8))
    add_sample(conn, "p", "2026-11-20T23:00:01+09:00", (1, 2, 3))   # = 14:00:01Z, 먼저 와야 함
    add_sample(conn, "p", "2026-11-20T14:00:03Z", (9, 9, 9), bed="OUT_OF_BED")
    add_sample(conn, "p", "2026-11-20T14:00:04Z", (9, 9, 9), bed="UNKNOWN")
    add_sample(conn, "p", "2026-11-20T14:00:05Z", (9, 9, 9), phase="INTERVENING")
    t, g = db.load_samples(conn, "p")
    assert t.dtype == np.dtype("datetime64[ms]")
    assert list(t) == [np.datetime64("2026-11-20T14:00:01"), np.datetime64("2026-11-20T14:00:02")]
    assert np.allclose(g, [[1, 2, 3], [0, 0, 9.8]])
    t, g = db.load_samples(conn, "nobody")
    assert len(t) == 0 and g.shape == (0, 3)


def test_load_samples_only_within_72_hours_before_measurement_end(conn):
    add_participant(conn, "p"); add_upload_completed(conn, "p", ended_at="2026-11-22T12:00:00+09:00")
    add_sample(conn, "p", "2026-11-19T11:59:59.999+09:00", (1, 0, 0))  # 구간 시작 직전(수요일 밤 쪽)
    add_sample(conn, "p", "2026-11-19T12:00:00+09:00", (2, 0, 0))      # 구간 시작 = 종료 - 72시간
    add_sample(conn, "p", "2026-11-22T11:59:59.999+09:00", (3, 0, 0))
    add_sample(conn, "p", "2026-11-22T12:00:00+09:00", (4, 0, 0))      # 종료 시각은 뺀다
    _, g = db.load_samples(conn, "p")
    assert list(g[:, 0]) == [2, 3]


def test_load_samples_without_upload_event_is_empty(conn):
    add_participant(conn, "p")
    add_sample(conn, "p", "2026-11-20T14:00:00Z", (0, 0, 9.8))
    t, g = db.load_samples(conn, "p")
    assert len(t) == 0 and g.shape == (0, 3)


def test_load_samples_streams_more_than_one_batch(conn, monkeypatch):
    monkeypatch.setattr(db, "FETCH_ROWS", 3)
    add_participant(conn, "p"); add_upload_completed(conn, "p")
    for i in range(7):
        add_sample(conn, "p", f"2026-11-20T14:00:{i:02d}Z", (i, 0, 0))
    _, g = db.load_samples(conn, "p")
    assert list(g[:, 0]) == list(range(7))


def schedule_rows(c, pid):
    return c.execute("select target_bedtime, wake_time from public.participant_schedule_history "
                     "where participant_id = %s order by effective_from", (pid,)).fetchall()


def test_schedule_history_trigger(conn):
    add_participant(conn, "p")  # 등록도 첫 이력으로 남는다
    upd = "update public.participants set target_bedtime = %s, wake_time = %s where participant_id = 'p'"
    conn.execute(upd, ("23:00", "07:00"))  # 앱이 동기화마다 보내는 같은 값: 남기지 않는다
    conn.execute("grant usage on schema public to anon; grant select on public.participants to anon")  # Supabase 기본 권한
    conn.execute("set role anon")  # 앱 역할은 이력 테이블 권한이 없어도 트리거로 기록된다
    conn.execute(upd, ("01:00", "09:00"))
    conn.execute("reset role")
    conn.execute("update public.participants set experiment_phase = 'ANALYZING' where participant_id = 'p'")
    assert schedule_rows(conn, "p") == [(time(23), time(7)), (time(1), time(9))]


def test_load_schedules(conn):
    add_participant(conn, "p")
    conn.execute("insert into public.participant_schedule_history (participant_id, effective_from, target_bedtime, "
                 "wake_time) values ('p', '2026-11-22T03:00:00Z', '01:00', '09:00'), "
                 "('p', '2026-11-20T03:00:00Z', '23:30', '07:00')")  # 넣은 순서와 상관없이 시간순
    assert db.load_schedules(conn, "p")[:2] == [  # 마지막 행은 등록 때 트리거가 남긴 것
        Schedule(np.datetime64("2026-11-20T03:00:00"), time(23, 30), time(7)),
        Schedule(np.datetime64("2026-11-22T03:00:00"), time(1), time(9)),
    ]


def test_success_flow(conn):
    add_participant(conn, "p"); add_upload_completed(conn, "p")
    aid = db.start_analysis(conn, "p")
    assert aid is not None and phase_of(conn, "p") == "ANALYZING"
    db.complete_analysis(conn, "p", aid, "0.1.0", [Candidate(0.1, -0.9, 0.4, 2, date(2026, 11, 21))])
    assert phase_of(conn, "p") == "INTERVENING"
    row = conn.execute("select representative_gravity_y, frequency, last_observed_on from public.posture_candidates "
                       "where participant_id = 'p'").fetchone()
    assert row == (-0.9, 2, date(2026, 11, 21))


def test_fail_then_retry_until_limit(conn):
    add_participant(conn, "p"); add_upload_completed(conn, "p")
    for _ in range(3):
        aid = db.start_analysis(conn, "p")
        assert aid is not None
        db.fail_analysis(conn, "p", aid, "NO_CANDIDATES", "none", "0.1.0")
        assert phase_of(conn, "p") == "FAILED"
    assert db.start_analysis(conn, "p") is None
    assert db.find_targets(conn) == []


def test_start_rejects_without_upload_event(conn):
    add_participant(conn, "p")
    with pytest.raises(psycopg.Error):
        db.start_analysis(conn, "p")
