#!/usr/bin/env bash
# 분석 배치를 수동으로 한 번 돌린다.
# cron과 같은 잠금을 쓰므로, cron 배치가 도는 중이면 겹쳐 돌지 않고 건너뛴다.
# 사용: worker/script/run.sh [--quiet]   (--quiet: 정상 종료 시 아무것도 출력하지 않음. cron용)
set -euo pipefail
QUIET=0; [ "${1:-}" = "--quiet" ] && QUIET=1
cd "$(dirname "$0")/.."

UV="${UV:-$(command -v uv || echo "$HOME/.local/bin/uv")}"
LOCK=/tmp/posture-worker.lock
mkdir -p logs

status=0
flock -n -E 75 "$LOCK" "$UV" run --env-file .env python -m posture_worker || status=$?

case "$status" in
  0)  [ "$QUIET" = 1 ] || echo "배치 완료" ;;
  75) echo "다른 배치가 실행 중이라 건너뜀" >&2 ;;
  *)  echo "배치 실패 (exit $status)" >&2 ;;
esac
if [ "$QUIET" = 0 ]; then
  echo "--- logs/worker.log 최근 20줄 ---"
  tail -n 20 logs/worker.log 2>/dev/null || echo "(로그 없음)"
fi
exit "$status"
