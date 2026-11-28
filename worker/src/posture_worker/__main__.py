"""워커 진입점: 대상 조회 → 참여자별 분석 루프."""

from posture_worker import clustering, db


def process_participant(conn, participant_id: str) -> None:
    """참여자 한 명의 분석 시도를 처음부터 끝까지 처리한다.

    순서:
        1. `db.start_analysis`로 시도를 연다.
           - 예외(참여자 없음, 이미 INTERVENING, 업로드 완료 이벤트 없음)는
             호출자에게 넘긴다.
           - `None`이면 재시도 한도(3회)에 도달한 것이므로 분석하지 않고 반환한다.
        2. `db.load_samples`로 측정 샘플을, `db.load_schedule`로 목표 취침·기상
           시각을 읽는다.
        3. `clustering.cluster`로 후보를 만든다.
        4. 후보가 하나 이상이면 `db.complete_analysis`, 군집화 중 예외가 나거나
           후보가 0개면 `db.fail_analysis`를 같은 attempt_id로 호출한다.

    `fail_analysis` 호출 자체가 실패하면 참여자는 ANALYZING으로 남는다.
    다음 실행의 `start_analysis`가 그 시도를 ABORTED로 마감하므로
    여기서 별도로 복구하지 않는다.
    """
    raise NotImplementedError


def main() -> None:
    """한 번의 워커 실행.

    - 접속 문자열은 환경 변수 `DATABASE_URL`에서 읽는다
      (Supavisor session pooler, docs/data-contract.md §7.2).
    - `db.find_targets`로 대상을 조회하고, 참여자마다 `process_participant`를
      순서대로 호출한다.
    - 한 참여자의 오류가 다른 참여자 처리를 막지 않도록 참여자 단위로 예외를
      잡아 로그만 남긴다.
    - 중복 실행 방지는 cron의 `flock`이 담당하므로 여기서는 잠금을 다루지 않는다.
    """
    raise NotImplementedError


if __name__ == "__main__":
    main()
