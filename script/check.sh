#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."

./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
