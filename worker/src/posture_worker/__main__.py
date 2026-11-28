"""워커 진입점: 대상 조회 → 참여자별 분석 루프.

cron이 10분마다 `flock -n`으로 한 번씩 실행한다(deploy/crontab).
로그는 LOG_DIR/worker.log에 남기고 `posture_worker.logview`로 본다.
"""

import logging
import os
import sys
from logging.handlers import RotatingFileHandler
from pathlib import Path

from posture_worker import clustering, db

log = logging.getLogger("posture_worker")

SUMMARY_MAX = 200

# fail_analysis error_code. ABORTED는 start_analysis가 쓰므로 여기서 쓰지 않는다.
NO_SAMPLES = "NO_SAMPLES"
NO_CANDIDATES = "NO_CANDIDATES"
CLUSTERING_ERROR = "CLUSTERING_ERROR"
LOAD_ERROR = "LOAD_ERROR"


def log_dir() -> Path:
    return Path(os.environ.get("LOG_DIR", Path(__file__).resolve().parents[2] / "logs"))


def setup_logging() -> None:
    d = log_dir()
    d.mkdir(parents=True, exist_ok=True)
    handler = RotatingFileHandler(d / "worker.log", maxBytes=5_000_000, backupCount=5, encoding="utf-8")
    handler.setFormatter(logging.Formatter("%(asctime)s %(levelname)s %(message)s"))
    log.addHandler(handler)
    log.setLevel(logging.INFO)


def _summary(e: BaseException) -> str:
    return f"{type(e).__name__}: {e}"[:SUMMARY_MAX]


def process_participant(conn, participant_id: str) -> None:
    """참여자 한 명의 분석 시도를 처음부터 끝까지 처리한다.

    `start_analysis`의 예외(대상 아님)는 호출자에게 넘긴다. `fail_analysis` 호출
    자체가 실패하면 참여자는 ANALYZING으로 남고, 다음 실행의 `start_analysis`가
    그 시도를 ABORTED로 마감하므로 여기서 복구하지 않는다.
    """
    version = clustering.ANALYSIS_VERSION
    attempt_id = db.start_analysis(conn, participant_id)
    if attempt_id is None:
        log.warning("%s: retry limit reached, left as FAILED", participant_id)
        return

    def fail(code: str, summary: str) -> None:
        db.fail_analysis(conn, participant_id, attempt_id, code, summary, version)
        log.warning("%s attempt=%s FAILED %s: %s", participant_id, attempt_id, code, summary)

    try:
        occurred_at, gravity = db.load_samples(conn, participant_id)
        bedtime, wake = db.load_schedule(conn, participant_id)
    except Exception as e:
        fail(LOAD_ERROR, _summary(e))
        return

    try:
        candidates = clustering.cluster(occurred_at, gravity, bedtime, wake)
    except clustering.NotEnoughSamples as e:
        fail(NO_SAMPLES, str(e)[:SUMMARY_MAX])
        return
    except Exception as e:
        fail(CLUSTERING_ERROR, _summary(e))
        return

    if not candidates:
        fail(NO_CANDIDATES, f"no end posture found in {len(occurred_at)} samples")
        return

    db.complete_analysis(conn, participant_id, attempt_id, version, candidates)
    log.info("%s attempt=%s SUCCESS candidates=%d samples=%d",
             participant_id, attempt_id, len(candidates), len(occurred_at))


def main() -> int:
    """한 번의 워커 실행. 한 참여자의 오류가 다른 참여자 처리를 막지 않는다."""
    setup_logging()
    try:
        with db.connect(os.environ["DATABASE_URL"]) as conn:
            targets = db.find_targets(conn)
            if targets:
                log.info("run start: %d target(s)", len(targets))
            for pid in targets:
                try:
                    process_participant(conn, pid)
                except Exception:
                    log.exception("%s: unhandled error", pid)
    except Exception:
        log.exception("run aborted")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
