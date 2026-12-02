"""process_participant 분기를 가짜 db·clustering으로 검증한다."""

from datetime import date, time
from uuid import uuid4

import numpy as np
import pytest

import posture_worker.__main__ as m
from posture_worker import clustering
from posture_worker.clustering import Candidate, Schedule

PID = "p1"
CAND = Candidate(0.0, -1.0, 0.0, 2, date(2026, 11, 21))


@pytest.fixture
def calls(monkeypatch):
    rec = {"attempt": uuid4(), "complete": [], "fail": []}
    monkeypatch.setattr(m.db, "start_analysis", lambda conn, pid: rec["attempt"])
    monkeypatch.setattr(m.db, "load_samples",
                        lambda conn, pid: (np.array(["2026-11-20T14:00"], dtype="datetime64[ms]"), np.zeros((1, 3))))
    monkeypatch.setattr(m.db, "load_schedules",
                        lambda conn, pid: [Schedule(np.datetime64(0, "s"), time(23), time(7))])
    monkeypatch.setattr(m.db, "complete_analysis", lambda conn, pid, aid, ver, c: rec["complete"].append((aid, c)))
    monkeypatch.setattr(m.db, "fail_analysis", lambda conn, pid, aid, code, s, ver: rec["fail"].append((aid, code)))
    return rec


def set_cluster(monkeypatch, fn):
    monkeypatch.setattr(m.clustering, "cluster", fn)


def test_success(calls, monkeypatch):
    set_cluster(monkeypatch, lambda *a: [CAND])
    m.process_participant(None, PID)
    assert calls["complete"] == [(calls["attempt"], [CAND])] and calls["fail"] == []


def test_retry_limit_skips_analysis(calls, monkeypatch):
    monkeypatch.setattr(m.db, "start_analysis", lambda conn, pid: None)
    set_cluster(monkeypatch, lambda *a: pytest.fail("must not cluster"))
    m.process_participant(None, PID)
    assert calls["complete"] == [] and calls["fail"] == []


def test_not_eligible_propagates(calls, monkeypatch):
    def boom(conn, pid):
        raise RuntimeError("measurement upload not completed")
    monkeypatch.setattr(m.db, "start_analysis", boom)
    with pytest.raises(RuntimeError):
        m.process_participant(None, PID)


@pytest.mark.parametrize(
    "cluster_fn, code",
    [
        (lambda *a: [], m.NO_CANDIDATES),
        (lambda *a: (_ for _ in ()).throw(clustering.NotEnoughSamples("3 points")), m.NO_SAMPLES),
        (lambda *a: (_ for _ in ()).throw(ValueError("bad")), m.CLUSTERING_ERROR),
    ],
)
def test_cluster_failures(calls, monkeypatch, cluster_fn, code):
    set_cluster(monkeypatch, cluster_fn)
    m.process_participant(None, PID)
    assert calls["fail"] == [(calls["attempt"], code)] and calls["complete"] == []


def test_load_error(calls, monkeypatch):
    def boom(conn, pid):
        raise OSError("connection lost")
    monkeypatch.setattr(m.db, "load_samples", boom)
    m.process_participant(None, PID)
    assert calls["fail"] == [(calls["attempt"], m.LOAD_ERROR)]
