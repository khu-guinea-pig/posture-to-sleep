#!/usr/bin/env bash
# 새 코드를 받아 적용한다: git pull → 의존성 동기화 → 로그 페이지 재시작.
# 분석 배치가 도는 중이면 끝날 때까지 기다렸다가 갱신한다.
# 사용: worker/script/update.sh
set -euo pipefail
cd "$(dirname "$0")/.."

UV="${UV:-$(command -v uv || echo "$HOME/.local/bin/uv")}"
LOCK=/tmp/posture-worker.lock

exec 9>"$LOCK"
echo "배치 잠금 대기..."
flock 9

git pull --ff-only
git log -1 --format='적용 커밋: %h %s'
"$UV" sync --frozen

# 로그 페이지를 새 코드로 다시 띄운다. 9번(잠금)은 넘기지 않는다.
pkill -f 'posture_worker.logview' || true
mkdir -p logs
nohup "$UV" run --env-file .env python -m posture_worker.logview >> logs/cron.log 2>&1 9>&- &
echo "로그 페이지 재시작 (pid $!)"
