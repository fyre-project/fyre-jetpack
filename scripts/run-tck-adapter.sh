#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

if [[ -z "${JAVA_HOME:-}" ]]; then
    if [[ -d "/Applications/Android Studio.app/Contents/jbr/Contents/Home" ]]; then
        export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
    fi
fi

if [[ -z "${ANDROID_HOME:-}" ]]; then
    if [[ -n "${ANDROID_SDK_ROOT:-}" ]]; then
        export ANDROID_HOME="${ANDROID_SDK_ROOT}"
    elif [[ -d "${HOME}/Library/Android/sdk" ]]; then
        export ANDROID_HOME="${HOME}/Library/Android/sdk"
    fi
fi

DEFAULT_TCK_DIR="${REPO_ROOT}/../fyre-tck"
FYRE_TCK_DIR="${FYRE_TCK_DIR:-${DEFAULT_TCK_DIR}}"
FYRE_TCK_DIR="$(cd "${FYRE_TCK_DIR}" && pwd)"
export FYRE_TCK_DIR

if [[ ! -f "${FYRE_TCK_DIR}/fixtures/wire/manifest.json" ]]; then
    echo "FAIL: FYRE_TCK_DIR (${FYRE_TCK_DIR}) does not contain fixtures/wire/manifest.json" >&2
    exit 1
fi

echo "=== Running fyre-jetpack TCK Conformance Suite (FYRE_TCK_DIR=${FYRE_TCK_DIR}) ==="
(
    cd "${REPO_ROOT}"
    ./gradlew :fyre-jetpack:testDebugUnitTest \
        --tests "dev.fyre.jetpack.FyreTckConformanceTest" \
        -Dfyre.tck.dir="${FYRE_TCK_DIR}" \
        --rerun-tasks \
        --no-daemon
)
echo "PASS: fyre-jetpack TCK conformance suite passed 100%."
