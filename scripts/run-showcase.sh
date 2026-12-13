#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

APP_PACKAGE="dev.fyre.showcase"
MAIN_ACTIVITY="dev.fyre.showcase.app.MainActivity"
APK_PATH="${PROJECT_ROOT}/app/build/outputs/apk/debug/app-debug.apk"

# Auto-detect Android Studio bundled JBR if JAVA_HOME is not explicitly configured.
if [[ -z "${JAVA_HOME:-}" ]]; then
    if [[ -d "/Applications/Android Studio.app/Contents/jbr/Contents/Home" ]]; then
        export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
    fi
fi

# Auto-detect Android SDK if ANDROID_HOME / ANDROID_SDK_ROOT is not set.
if [[ -z "${ANDROID_HOME:-}" ]]; then
    if [[ -n "${ANDROID_SDK_ROOT:-}" ]]; then
        export ANDROID_HOME="${ANDROID_SDK_ROOT}"
    elif [[ -d "${HOME}/Library/Android/sdk" ]]; then
        export ANDROID_HOME="${HOME}/Library/Android/sdk"
    fi
fi

if [[ -n "${ANDROID_HOME:-}" ]]; then
    export ANDROID_SDK_ROOT="${ANDROID_HOME}"
    export PATH="${ANDROID_HOME}/platform-tools:${ANDROID_HOME}/emulator:${PATH}"
fi

usage() {
    cat <<'EOF'
Usage: ./scripts/run-showcase.sh <command> [options]

Commands:
  test                      Run the full Gradle unit test suite across all modules
  build                     Assemble the debug Android APK (:app:assembleDebug)
  emulator [--route /path]  Boot an AVD if needed, build & install APK, and launch MainActivity

Examples:
  ./scripts/run-showcase.sh test
  ./scripts/run-showcase.sh build
  ./scripts/run-showcase.sh emulator
  ./scripts/run-showcase.sh emulator --route /vss
  ./scripts/run-showcase.sh emulator --route=/lifecycle
EOF
}

run_gradle() {
    (cd "${PROJECT_ROOT}" && ./gradlew "$@" --no-daemon)
}

wait_for_device_boot() {
    echo "Waiting for Android emulator/device to finish booting..."
    adb wait-for-device
    local tries=0
    while [[ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" != "1" ]]; do
        tries=$((tries + 1))
        if [[ "${tries}" -gt 120 ]]; then
            echo "Timed out waiting for Android device boot completion." >&2
            exit 1
        fi
        sleep 2
    done
    adb shell input keyevent 82 >/dev/null 2>&1 || true
}

ensure_emulator_running() {
    if ! command -v adb >/dev/null 2>&1; then
        echo "Error: 'adb' not found. Ensure Android SDK platform-tools are installed in ~/Library/Android/sdk." >&2
        exit 1
    fi

    local online_devices
    online_devices="$(adb devices | awk 'NR>1 && $2=="device" {print $1}')"
    if [[ -n "${online_devices}" ]]; then
        echo "Using connected Android device/emulator: $(echo "${online_devices}" | head -n 1)"
        return 0
    fi

    if ! command -v emulator >/dev/null 2>&1; then
        echo "Error: No online Android device found and 'emulator' binary is not available." >&2
        exit 1
    fi

    local avd_name
    avd_name="$(emulator -list-avds | head -n 1)"
    if [[ -z "${avd_name}" ]]; then
        echo "Error: No Android Virtual Devices (AVDs) configured. Create one in Android Studio Device Manager." >&2
        exit 1
    fi

    echo "Booting AVD '${avd_name}'..."
    nohup emulator -avd "${avd_name}" -no-snapshot-save >/tmp/fyre-jetpack-emulator.log 2>&1 &
    wait_for_device_boot
}

COMMAND="${1:-}"
if [[ -z "${COMMAND}" || "${COMMAND}" == "-h" || "${COMMAND}" == "--help" ]]; then
    usage
    exit 0
fi
shift

case "${COMMAND}" in
    test)
        run_gradle test
        ;;

    build)
        run_gradle :app:assembleDebug
        echo "Built APK: ${APK_PATH}"
        ;;

    emulator)
        ROUTE_ARG=""
        while [[ $# -gt 0 ]]; do
            case "$1" in
                --route)
                    ROUTE_ARG="${2:-}"
                    shift 2
                    ;;
                --route=*)
                    ROUTE_ARG="${1#--route=}"
                    shift
                    ;;
                *)
                    echo "Unknown option for emulator: $1" >&2
                    usage
                    exit 1
                    ;;
            esac
        done

        run_gradle :app:assembleDebug
        ensure_emulator_running

        echo "Installing ${APK_PATH}..."
        adb install -r "${APK_PATH}"

        if [[ -n "${ROUTE_ARG}" ]]; then
            echo "Launching ${APP_PACKAGE}/${MAIN_ACTIVITY} with route=${ROUTE_ARG}..."
            adb shell am start -n "${APP_PACKAGE}/${MAIN_ACTIVITY}" --es route "${ROUTE_ARG}"
        else
            echo "Launching ${APP_PACKAGE}/${MAIN_ACTIVITY}..."
            adb shell am start -n "${APP_PACKAGE}/${MAIN_ACTIVITY}"
        fi
        ;;

    *)
        echo "Unknown command: ${COMMAND}" >&2
        usage
        exit 1
        ;;
esac
