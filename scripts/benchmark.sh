#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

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

echo "=== 1. Running Performance Budget Benchmarks ==="
(cd "${PROJECT_ROOT}" && ./gradlew :fyre-jetpack:testDebugUnitTest --tests "dev.fyre.jetpack.FyrePerformanceBenchmarkTests" --info | grep -E "BENCHMARK|PASSED|FAILED" || true)
(cd "${PROJECT_ROOT}" && ./gradlew :fyre-jetpack:testDebugUnitTest --tests "dev.fyre.jetpack.FyrePerformanceBenchmarkTests")

echo ""
echo "=== 2. Assembling APKs (:app, :app-wear, :fyre-starter) ==="
(cd "${PROJECT_ROOT}" && ./gradlew :app:assembleDebug :app-wear:assembleDebug :fyre-starter:assembleDebug)

echo ""
echo "=== 3. APK Manifest Privacy & Permission Audit ==="
FORBIDDEN_PERMS=(
    "ACCESS_FINE_LOCATION"
    "ACCESS_COARSE_LOCATION"
    "ACCESS_BACKGROUND_LOCATION"
    "POST_NOTIFICATIONS"
    "ACTIVITY_RECOGNITION"
    "HIGH_SAMPLING_RATE_SENSORS"
    "BODY_SENSORS"
)

AAPT2_BIN=""
if [[ -n "${ANDROID_HOME:-}" && -d "${ANDROID_HOME}/build-tools" ]]; then
    AAPT2_BIN="$(find "${ANDROID_HOME}/build-tools" -name aapt2 -type f 2>/dev/null | sort -V | tail -n 1 || true)"
fi

audit_apk_permissions() {
    local label="$1"
    local apk_path="$2"
    local merged_manifest="$3"

    if [[ ! -f "${apk_path}" ]]; then
        echo "FAIL: Missing APK for ${label} at ${apk_path}" >&2
        exit 1
    fi

    local apk_size_kb
    apk_size_kb="$(du -k "${apk_path}" | awk '{print $1}')"
    echo "Auditing ${label} (${apk_size_kb} KB): ${apk_path}"

    local perms_output=""
    if [[ -n "${AAPT2_BIN}" ]]; then
        perms_output="$("${AAPT2_BIN}" dump permissions "${apk_path}")"
    elif [[ -f "${merged_manifest}" ]]; then
        perms_output="$(grep -E "uses-permission" "${merged_manifest}" || true)"
    else
        echo "FAIL: Neither aapt2 nor merged manifest available for ${label}" >&2
        exit 1
    fi

    echo "  Declared permissions:"
    if [[ -n "${perms_output}" ]]; then
        printf '%s\n' "${perms_output}" | sed 's/^/    /'
    else
        echo "    (none)"
    fi

    local perm
    for perm in "${FORBIDDEN_PERMS[@]}"; do
        if printf '%s\n' "${perms_output}" | grep -q "${perm}"; then
            echo "FAIL: Forbidden privacy permission '${perm}' found in ${label}!" >&2
            exit 1
        fi
    done
    echo "  PASS: Zero location/motion/notification permissions in ${label}."
}

audit_apk_permissions ":app" \
    "${PROJECT_ROOT}/app/build/outputs/apk/debug/app-debug.apk" \
    "${PROJECT_ROOT}/app/build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml"

audit_apk_permissions ":app-wear" \
    "${PROJECT_ROOT}/app-wear/build/outputs/apk/debug/app-wear-debug.apk" \
    "${PROJECT_ROOT}/app-wear/build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml"

audit_apk_permissions ":fyre-starter" \
    "${PROJECT_ROOT}/Example/FyreStarter/build/outputs/apk/debug/fyre-starter-debug.apk" \
    "${PROJECT_ROOT}/Example/FyreStarter/build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml"

echo ""
echo "=== 4. Source Privacy Boundary & R8 Consumer Rules Audit ==="
FORBIDDEN_IMPORTS="LocationManager|SensorManager|NotificationManagerCompat"
for dir in "fyre-jetpack/src/main" "fyre-showcase-kit/src/main" "app/src/main" "app-wear/src/main" "Example/FyreStarter/src/main"; do
    if grep -rnE "${FORBIDDEN_IMPORTS}" "${PROJECT_ROOT}/${dir}" >/dev/null 2>&1; then
        echo "FAIL: Forbidden opt-in hardware/notification API reference found in ${dir}:" >&2
        grep -rnE "${FORBIDDEN_IMPORTS}" "${PROJECT_ROOT}/${dir}" >&2
        exit 1
    fi
done
echo "  PASS: Zero LocationManager/SensorManager/NotificationManagerCompat references in core/showcase/starter modules."

CONSUMER_RULES="${PROJECT_ROOT}/fyre-jetpack/consumer-rules.pro"
if [[ ! -f "${CONSUMER_RULES}" ]] || ! grep -q "FyreDiagnosticsOverlay" "${CONSUMER_RULES}"; then
    echo "FAIL: Missing R8 stripping rules in ${CONSUMER_RULES}" >&2
    exit 1
fi
echo "  PASS: R8 consumer-rules.pro present with DEBUG overlay stripping rules."

echo ""
echo "ALL BENCHMARKS AND PRIVACY AUDITS PASSED."
