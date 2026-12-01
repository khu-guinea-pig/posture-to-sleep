"""hdbscan_end_posture_1128.ipynb 9-1 단위 테스트를 옮긴 것."""

from datetime import date, time

import numpy as np
import pytest

from posture_worker.clustering import (
    KST_OFFSET,
    MIN_POINTS,
    NotEnoughSamples,
    _assign_nights,
    _downsample,
    _end_postures,
    _night_end,
    _onset,
    cluster,
)

B, W = time(23, 0), time(7, 0)


def utc(s):
    """KST 시각 문자열 → UTC datetime64 (워커 입력 형식)"""
    return np.datetime64(s) - KST_OFFSET


def night_of(s, bed, wake):
    n = _assign_nights(np.array([utc(s)]).astype("datetime64[s]"), bed, wake)[0]
    return None if np.isnat(n) else str(n)


def test_assign_nights():
    # 자정을 넘는 구간 (23:00 취침 → 22:30 ~ 07:00)
    assert night_of("2026-11-20T22:29:59", B, W) is None
    assert night_of("2026-11-20T22:30:00", B, W) == "2026-11-20"
    assert night_of("2026-11-21T02:00:00", B, W) == "2026-11-20"
    assert night_of("2026-11-21T06:59:59", B, W) == "2026-11-20"
    assert night_of("2026-11-21T07:00:00", B, W) is None
    # 취침 30분 전이 전날로 넘어감 (00:10 취침 → 23:40 ~ 08:00)
    assert night_of("2026-11-20T23:50:00", time(0, 10), time(8, 0)) == "2026-11-20"
    assert night_of("2026-11-21T00:30:00", time(0, 10), time(8, 0)) == "2026-11-20"
    # 자정을 넘지 않는 구간 (01:00 취침 → 00:30 ~ 09:00)
    assert night_of("2026-11-21T00:40:00", time(1, 0), time(9, 0)) == "2026-11-21"
    assert night_of("2026-11-20T23:00:00", time(1, 0), time(9, 0)) is None


def test_end_postures():
    t = utc("2026-11-21T00:00:00").astype("datetime64[s]") + np.arange(0, 600, 10).astype("timedelta64[s]")  # 10분
    n = np.full(len(t), np.datetime64("2026-11-20"), dtype="datetime64[D]")

    lab = np.zeros(len(t), int)
    lab[-30:] = 1  # 마지막 5분 = 군집 1
    assert _end_postures(t, lab, n, B, W) == {date(2026, 11, 20): 1}

    lab = np.zeros(len(t), int)
    lab[-30:] = [1, 2] * 15  # 15 대 15, 군집 2가 마지막
    assert _end_postures(t, lab, n, B, W) == {date(2026, 11, 20): 2}

    lab = np.zeros(len(t), int)
    lab[-30:] = -1  # 전부 노이즈
    assert _end_postures(t, lab, n, B, W) == {}

    lab = np.zeros(len(t), int)
    lab[-30:-5] = -1
    lab[-5:] = 3  # 노이즈가 많아도 노이즈 제외 최빈
    assert _end_postures(t, lab, n, B, W) == {date(2026, 11, 20): 3}


def test_night_end():
    # 자정을 넘는 구간은 다음 날 기상, 넘지 않는 구간은 같은 날 기상
    assert _night_end(np.datetime64("2026-11-20"), B, W) == utc("2026-11-21T07:00:00")
    assert _night_end(np.datetime64("2026-11-21"), time(1, 0), time(9, 0)) == utc("2026-11-21T09:00:00")


def test_onset_skips_morning_use():
    def at(*kst):
        return np.array([utc(s) for s in kst]).astype("datetime64[s]")

    end = utc("2026-11-21T10:00:00")
    # 03:15 이후 잠들었다가 08:39에 깨서 폰을 씀: 가장 긴 공백(03:15→08:39) 앞이 입면
    assert _onset(at("2026-11-21T03:00:00", "2026-11-21T03:15:00", "2026-11-21T08:39:00", "2026-11-21T09:59:00"), end) \
        == utc("2026-11-21T03:15:00")
    # 아침 사용이 없으면 마지막 샘플이 입면(마지막 샘플 → 기상 시각이 가장 긴 공백)
    assert _onset(at("2026-11-21T02:00:00", "2026-11-21T02:50:00"), end) == utc("2026-11-21T02:50:00")


def test_end_postures_ignores_morning_use():
    # 00:00~00:10 사용 뒤 잠듦(군집 1), 05:30~05:40 아침 사용(군집 2), 기상 07:00
    night = utc("2026-11-21T00:00:00").astype("datetime64[s]") + np.arange(0, 600, 10).astype("timedelta64[s]")
    morning = utc("2026-11-21T05:30:00").astype("datetime64[s]") + np.arange(0, 600, 10).astype("timedelta64[s]")
    t = np.concatenate([night, morning])
    lab = np.concatenate([np.ones(len(night), int), np.full(len(morning), 2)])
    n = np.full(len(t), np.datetime64("2026-11-20"), dtype="datetime64[D]")
    assert _end_postures(t, lab, n, B, W) == {date(2026, 11, 20): 1}


def test_downsample():
    # 10초 창마다 첫 샘플, 정렬 안 된 입력도 처리
    ts = np.datetime64("2026-11-21T00:00:00") + np.array([12, 0, 3, 25, 11]).astype("timedelta64[s]")
    gv = np.array([[0, 0, 2.0], [1, 0, 0], [0, 1, 0], [0, 0, -1], [0, 3, 0]])
    td, Xd = _downsample(ts, gv)
    assert [int(x) for x in (td - td[0]).astype(int)] == [0, 11, 25]
    assert np.allclose(Xd, [[1, 0, 0], [0, 1, 0], [0, 0, -1]])


def test_not_enough_samples():
    with pytest.raises(NotEnoughSamples):
        cluster(np.array([], dtype="datetime64[ms]"), np.empty((0, 3)), B, W)
    # 1 Hz로 10분 미만 → 다운샘플 후 MIN_POINTS 미만
    t = utc("2026-11-20T23:00") + np.arange((MIN_POINTS - 1) * 10).astype("timedelta64[s]")
    with pytest.raises(NotEnoughSamples):
        cluster(t, np.tile([0.0, 0.0, 9.8], (len(t), 1)), B, W)


def test_cluster_synthetic_three_nights():
    # 자세 A(왼쪽으로 누움)·B(세로)를 오가다가, 1·2밤은 A, 3밤은 B로 끝남
    rng = np.random.default_rng(0)
    A, Bv = np.array([-1.0, 0, -0.3]), np.array([0, -1.0, 0.4])

    def segment(start_kst, minutes, v):
        tt = utc(start_kst) + np.arange(minutes * 60).astype("timedelta64[s]")  # 1 Hz (Android)
        g = v / np.linalg.norm(v) + rng.normal(0, 0.03, (len(tt), 3))
        return tt, g * 9.81  # m/s² 원시 값

    parts = [
        segment("2026-11-20T23:30", 20, Bv),
        segment("2026-11-20T23:50", 20, A),
        segment("2026-11-21T23:10", 15, A),
        segment("2026-11-21T23:25", 10, Bv),
        segment("2026-11-21T23:35", 15, A),
        segment("2026-11-23T00:20", 20, A),
        segment("2026-11-23T00:40", 15, Bv),
        segment("2026-11-23T12:00", 30, A),  # 낮 데이터: 군집화엔 쓰지만 어느 밤에도 안 들어감
    ]
    occ = np.concatenate([p[0] for p in parts])
    grav = np.concatenate([p[1] for p in parts])

    cands = cluster(occ, grav, B, W)
    assert len(cands) == 2
    cA, cB = cands

    def ang(c, v):
        rep = [c.representative_gravity_x, c.representative_gravity_y, c.representative_gravity_z]
        return np.degrees(np.arccos(np.dot(rep, v / np.linalg.norm(v))))

    assert ang(cA, A) < 5 and cA.frequency == 2 and cA.last_observed_on == date(2026, 11, 21)
    assert ang(cB, Bv) < 5 and cB.frequency == 1 and cB.last_observed_on == date(2026, 11, 22)  # 11/23 00:20 → 11/22 밤
