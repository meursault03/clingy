#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

MODE="full"
case "${1:-}" in
  --fast)
    MODE="fast"
    ;;
  "")
    MODE="full"
    ;;
  -h|--help)
    echo "Usage: ./scripts/check.sh [--fast]"
    echo "  --fast   Run JVM unit tests, Detekt, and Worker tests"
    echo "  default  Run --fast plus lintDebug, assembleDebug, and Firestore rules tests (if emulator available)"
    exit 0
    ;;
  *)
    echo "Unknown argument: $1" >&2
    exit 2
    ;;
esac

echo "==> [fast] Gradle JVM unit tests + Detekt"
./gradlew testDebugUnitTest detektDebug

echo "==> [fast] Worker tests"
node --test worker/test/worker.test.mjs

if [[ "$MODE" == "fast" ]]; then
  echo "==> Fast checks passed."
  exit 0
fi

echo "==> [full] Screenshot verification + Android Lint + Debug APK"
./gradlew verifyRoborazziDebug lintDebug assembleDebug

echo "==> [full] Firestore rules tests"
if command -v firebase >/dev/null 2>&1 && [[ -d firebase-tests/node_modules ]]; then
  NODE_BIN="$(command -v node)"
  firebase emulators:exec --project demo-clingy --only firestore "$NODE_BIN --test firebase-tests/firestore.rules.test.mjs"
else
  echo "Skipping Firestore rules tests (firebase CLI or firebase-tests/node_modules unavailable)."
fi

echo "==> Full checks passed."
