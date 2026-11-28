"""Raspberry Pi 자세 분석 워커.

cron이 `flock -n <lock> python -m posture_worker`로 한 번씩 실행한다.
상태 전이와 재시도 규칙은 docs/architecture.md §5.1, 호출 순서와 접속 방식은
docs/data-contract.md §4·§7.2를 따른다.
"""
