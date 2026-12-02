"""측정 샘플을 군집화해 자세 후보를 만든다. I/O가 없는 순수 함수만 둔다.

기준: ~/bedtime_position/hdbscan_end_posture_1128.ipynb 8절 구현안
(실제 데이터 17밤 중 16밤이 노트북 결과와 10° 이내로 일치).
"""

from dataclasses import dataclass
from datetime import date, time

import numpy as np
from sklearn.cluster import HDBSCAN

ANALYSIS_VERSION = "0.5.0"
"""analysis_attempts·posture_candidates에 기록할 분석 버전. 알고리즘이나 파라미터를 바꾸면 올린다.
0.2.0: 샘플 중력이 화면 내용 축(display_rotation 기준)으로 저장되기 시작한 뒤의 분석. 알고리즘은 0.1.0과 같다.
0.3.0: 입면 시점을 밤의 마지막 샘플 대신 가장 긴 무사용 구간 직전 샘플로 잡는다(기상 전 아침 사용 제외).
0.4.0: 밤을 현재 일정 하나가 아니라 샘플 시각에 유효했던 일정(participant_schedule_history)으로 나눈다.
0.5.0: 측정 종료(일 12:00 KST) 직전 72시간(목·금·토 밤)의 샘플만 쓴다(db.load_samples). 알고리즘은 0.4.0과 같다."""

DOWNSAMPLE_SEC = 10
PRE_BEDTIME_SEC = 30 * 60
END_WINDOW_SEC = 5 * 60
KST_OFFSET = np.timedelta64(9, "h")  # Asia/Seoul은 서머타임이 없어 +9시간 고정
MIN_CLUSTER_FRAC = 0.05  # min_cluster_size = 다운샘플한 점 개수의 5%
MIN_SAMPLES = 10
MIN_POINTS = 60  # 다운샘플 후 최소 점 개수(10분 분량). 미만이면 NO_SAMPLES로 실패 처리한다.


class NotEnoughSamples(Exception):
    """다운샘플한 점이 MIN_POINTS보다 적어 군집화하지 않는다."""


@dataclass(frozen=True)
class Candidate:
    """자세 후보 하나. 필드는 posture_candidates 테이블의 열과 대응한다."""

    representative_gravity_x: float
    representative_gravity_y: float
    representative_gravity_z: float
    frequency: int
    last_observed_on: date


@dataclass(frozen=True)
class Schedule:
    """effective_from(UTC datetime64)부터 유효한 수면 일정. 첫 일정은 그 이전 샘플에도 쓴다."""

    effective_from: np.datetime64
    target_bedtime: time
    wake_time: time


def _downsample(occurred_at: np.ndarray, gravity: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    """10초 창마다 첫 샘플을 정규화해 쓴다. 평균은 자세 전환 창에서 가짜 중간 자세를 만들어 쓰지 않는다."""
    order = np.argsort(occurred_at, kind="stable")
    sec = occurred_at[order].astype("datetime64[s]").astype(np.int64)
    _, first = np.unique(sec // DOWNSAMPLE_SEC, return_index=True)
    g = gravity[order][first]
    return occurred_at[order][first].astype("datetime64[s]"), g / np.linalg.norm(g, axis=1, keepdims=True)


def _seconds_of_day(t: time) -> int:
    return t.hour * 3600 + t.minute * 60 + t.second


def _assign_nights(t_utc: np.ndarray, target_bedtime: time, wake_time: time) -> np.ndarray:
    """각 점의 밤 날짜(datetime64[D]). 목표 취침 30분 전 ~ 기상 시각 밖이면 NaT."""
    local = t_utc + KST_OFFSET
    day = local.astype("datetime64[D]")
    sod = (local - day).astype("timedelta64[s]").astype(np.int64)
    start = (_seconds_of_day(target_bedtime) - PRE_BEDTIME_SEC) % 86400
    wake = _seconds_of_day(wake_time)
    night = np.full(len(t_utc), np.datetime64("NaT", "D"), dtype="datetime64[D]")
    if start < wake:  # 구간이 자정을 넘지 않음 (예: 00:30 ~ 09:00)
        m = (sod >= start) & (sod < wake)
        night[m] = day[m]
    else:  # 자정을 넘음: 자정 이후 부분은 전날 밤
        m = sod >= start
        night[m] = day[m]
        m = sod < wake
        night[m] = day[m] - np.timedelta64(1, "D")
    return night


def _night_end(night: np.datetime64, target_bedtime: time, wake_time: time) -> np.datetime64:
    """밤 날짜의 기상 시각(UTC datetime64[s]). 구간이 자정을 넘으면 다음 날 기상 시각이다."""
    start = (_seconds_of_day(target_bedtime) - PRE_BEDTIME_SEC) % 86400
    wake = _seconds_of_day(wake_time)
    day = night + (np.timedelta64(0, "D") if start < wake else np.timedelta64(1, "D"))
    return day.astype("datetime64[s]") + np.timedelta64(wake, "s") - KST_OFFSET


def _onset(times: np.ndarray, night_end: np.datetime64) -> np.datetime64:
    """입면 시점: 가장 긴 무사용 구간 바로 앞의 샘플 시각.

    샘플은 폰을 쓰는 동안(화면 켜짐)에만 쌓이므로 샘플 사이 공백이 곧 쓰지 않은 시간이다. 마지막 샘플부터
    기상 시각까지도 공백으로 친다. 그래서 잠든 뒤 기상 전에 깨어 폰을 쓴 아침 구간은 입면으로 뽑히지 않는다.
    """
    times = np.sort(times)
    gaps = np.append(times[1:], night_end) - times
    return times[np.argmax(gaps)]


def _crosses_midnight(s: Schedule) -> bool:
    return (_seconds_of_day(s.target_bedtime) - PRE_BEDTIME_SEC) % 86400 >= _seconds_of_day(s.wake_time)


def _schedule_index(t_utc: np.ndarray, schedules: list[Schedule]) -> np.ndarray:
    """각 점의 시각에 유효했던 일정의 번호. schedules는 effective_from 오름차순이다."""
    starts = np.array([s.effective_from for s in schedules], dtype="datetime64[s]")
    return np.clip(np.searchsorted(starts, t_utc, side="right") - 1, 0, None)


def _wake_dates(t_utc: np.ndarray, schedules: list[Schedule], which: np.ndarray) -> np.ndarray:
    """각 점이 속한 밤의 기상 날짜(datetime64[D]). 구간 밖이면 NaT.

    밤을 시작 날짜 대신 기상 날짜로 묶는다. 일정이 바뀌면 서로 다른 두 밤이 같은 날 시작할 수 있고(01:00 취침 →
    같은 날 낮에 23:00으로 변경), 구간 도중에 바뀐 한 밤이 다른 날 시작한 것처럼 갈라질 수 있어서다.
    일정이 하나면 시작 날짜와 일대일이라 결과가 같다.
    """
    out = np.full(len(t_utc), np.datetime64("NaT", "D"), dtype="datetime64[D]")
    for i, s in enumerate(schedules):
        m = which == i
        out[m] = _assign_nights(t_utc[m], s.target_bedtime, s.wake_time) + np.timedelta64(int(_crosses_midnight(s)), "D")
    return out


def _end_postures(
    t: np.ndarray, labels: np.ndarray, schedules: list[Schedule], which: np.ndarray
) -> dict[date, tuple[int, date]]:
    """밤의 기상 날짜 → (입면 자세 군집, 밤 날짜). 입면 시점까지 5분이 전부 노이즈인 밤은 빠진다.

    밤 날짜(구간이 시작한 날짜)와 기상 시각은 그 밤의 마지막 점에 유효했던 일정으로 정한다. t는 시간순이다.
    """
    wake_date = _wake_dates(t, schedules, which)
    picks = {}
    for d in np.unique(wake_date[~np.isnat(wake_date)]):
        idx = np.flatnonzero(wake_date == d)
        s = schedules[which[idx[-1]]]
        night = d - np.timedelta64(int(_crosses_midnight(s)), "D")
        onset = _onset(t[idx], _night_end(night, s.target_bedtime, s.wake_time))
        near = (t[idx] > onset - np.timedelta64(END_WINDOW_SEC, "s")) & (t[idx] <= onset)
        w = idx[near & (labels[idx] >= 0)]
        if len(w) == 0:
            continue
        cs, counts = np.unique(labels[w], return_counts=True)
        top = cs[counts == counts.max()]
        k = int(max(top, key=lambda c: t[w][labels[w] == c].max()))  # 동점이면 더 늦게 나타난 군집
        picks[d.item()] = (k, night.item())
    return picks


def cluster(
    occurred_at: np.ndarray,
    gravity: np.ndarray,
    schedules: list[Schedule],
) -> list[Candidate]:
    """중력 벡터를 군집화해 자세 후보 목록을 반환한다.

    Args:
        occurred_at: shape (n,) UTC 기준 datetime64 배열(시간대 정보 없음)
        gravity: shape (n, 3) 배열. 단위(m/s², g)는 정규화하므로 무관하다.
        schedules: 참여자의 수면 일정 이력(effective_from 오름차순, 1개 이상). 밤 단위를 나누는 데 쓴다.

    Returns:
        frequency, last_observed_on 내림차순으로 정렬한 후보 목록.
        입면 자세로 뽑힌 군집이 없으면 빈 목록이며, 호출자가 fail_analysis로 처리한다.

    Raises:
        NotEnoughSamples: 다운샘플한 점이 MIN_POINTS(10분 분량)보다 적을 때.
            HDBSCAN은 점이 min_samples보다 적으면 오류를 내므로 그 전에 걸러낸다.

    절차:
        1. 다운샘플링: 10초 창마다 첫 샘플을 정규화해 쓴다.
        2. 군집화: 다운샘플한 전체 점을 `sklearn.cluster.HDBSCAN`으로 한 번에
           군집화한다 (min_cluster_size = 점 개수의 5%, min_samples = 10).
        3. 밤 나누기: Asia/Seoul 시각 기준 목표 취침 30분 전 ~ 기상 시각을 하나의
           밤으로 보고 구간이 시작한 날짜를 그 밤의 날짜로 쓴다. 각 샘플에는 그 시각에
           유효했던 일정을 쓰고(앱도 그 일정으로 샘플을 걸러 저장했다), 같은 날 기상하는
           샘플을 한 밤으로 묶는다. 구간 밖 샘플은 군집화에는 쓰지만 어느 밤에도 넣지 않는다.
        4. 입면 시점: 각 밤에서 가장 긴 무사용 구간(샘플 사이 공백, 마지막 샘플부터
           기상 시각까지 포함) 바로 앞의 샘플 시각. 기상 전 아침 사용을 거른다.
        5. 입면 자세: 입면 시점까지 5분 안에서 노이즈(-1)를 뺀 최빈 군집.
           동점이면 더 늦게 나타난 군집. 전부 노이즈면 그 밤은 없다.
        6. 후보: 입면 자세로 한 번이라도 뽑힌 군집만 후보로 만든다.
           - frequency: 입면 자세로 뽑힌 밤의 수
           - last_observed_on: 입면 자세로 뽑힌 마지막 밤의 날짜
           - 대표 벡터: 군집 점들의 평균을 다시 정규화한 값
    """
    t, X = _downsample(occurred_at, gravity)
    if len(X) < MIN_POINTS:
        raise NotEnoughSamples(f"{len(X)} points after downsampling (minimum {MIN_POINTS})")
    labels = HDBSCAN(
        min_cluster_size=max(2, round(MIN_CLUSTER_FRAC * len(X))),
        min_samples=MIN_SAMPLES,
        copy=True,
    ).fit_predict(X)
    picks = _end_postures(t, labels, schedules, _schedule_index(t, schedules))
    out = []
    for c in {k for k, _ in picks.values()}:
        v = X[labels == c].mean(0)
        v /= np.linalg.norm(v)
        days = [night for k, night in picks.values() if k == c]
        out.append(Candidate(float(v[0]), float(v[1]), float(v[2]), len(days), max(days)))
    return sorted(out, key=lambda c: (c.frequency, c.last_observed_on), reverse=True)
