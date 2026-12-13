#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

MAIN_PACKAGE="dev.fyre.showcase"
MAIN_ACTIVITY="dev.fyre.showcase.app.MainActivity"
MAIN_APK_PATH="${PROJECT_ROOT}/app/build/outputs/apk/debug/app-debug.apk"

WEAR_PACKAGE="dev.fyre.showcase.wear"
WEAR_ACTIVITY="dev.fyre.showcase.wear.WearMainActivity"
WEAR_APK_PATH="${PROJECT_ROOT}/app-wear/build/outputs/apk/debug/app-wear-debug.apk"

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
Fyre Jetpack Showcase Multi-Device Launcher
Supports Android Phone, Tablet, Foldable, Android TV, Wear OS Watch, and Android XR.

Usage:
  ./scripts/run-showcase.sh list                       List all 6 targets, installed AVDs & active ADB devices
  ./scripts/run-showcase.sh test                       Run the full Gradle unit & Robolectric UI test suite
  ./scripts/run-showcase.sh build                      Assemble both debug APKs (:app and :app-wear)
  ./scripts/run-showcase.sh phone [--route /path]      Build & launch :app on Phone AVD (default: dine_pixel_8)
  ./scripts/run-showcase.sh tablet [--route /path]     Build & launch :app on Tablet AVD (default: fyre_tablet)
  ./scripts/run-showcase.sh fold [--route /path]       Build & launch :app on Foldable AVD (default: fyre_fold)
  ./scripts/run-showcase.sh tv [--route /path]         Build & launch :app on Android TV AVD (default: fyre_tv)
  ./scripts/run-showcase.sh watch [--route /path]      Build & launch :app-wear on Wear OS AVD (default: fyre_watch)
  ./scripts/run-showcase.sh xr [--route /path]         Build & launch :app on Android XR AVD (default: fyre_xr)
  ./scripts/run-showcase.sh multi [targets...]         Build once & launch multiple targets (default: phone tablet fold tv watch xr)
  ./scripts/run-showcase.sh emulator [--route /path]   Alias for 'phone'

Options for device targets:
  --route /path          Jump directly to a showcase route (e.g. /vss, /animations, /device-native)
  --avd <avd_name>       Override auto-selected Android Virtual Device name
  --no-build             Reuse existing built APK instead of running Gradle assembleDebug

Examples:
  ./scripts/run-showcase.sh list
  ./scripts/run-showcase.sh test
  ./scripts/run-showcase.sh build
  ./scripts/run-showcase.sh phone --route /vss
  ./scripts/run-showcase.sh tablet --route /device-native
  ./scripts/run-showcase.sh fold --route /layout
  ./scripts/run-showcase.sh tv --route /animations
  ./scripts/run-showcase.sh watch --route /counter
  ./scripts/run-showcase.sh xr --route /device-native
  ./scripts/run-showcase.sh multi phone tablet watch --route /vss
EOF
}

run_gradle() {
    (cd "${PROJECT_ROOT}" && ./gradlew "$@" --no-daemon)
}

list_installed_avds() {
    if command -v emulator >/dev/null 2>&1; then
        emulator -list-avds 2>/dev/null | sed '/^[[:space:]]*$/d' || true
    fi
}

avd_exists() {
    local name="$1"
    list_installed_avds | grep -Fxq "${name}"
}

default_avd_label_for_target() {
    case "$1" in
        phone)  echo "dine_pixel_8" ;;
        tablet) echo "fyre_tablet" ;;
        fold)   echo "fyre_fold" ;;
        tv)     echo "fyre_tv" ;;
        watch)  echo "fyre_watch" ;;
        xr)     echo "fyre_xr" ;;
        *)      echo "" ;;
    esac
}

resolve_avd_for_target() {
    local target="$1"
    local installed
    installed="$(list_installed_avds)"
    if [[ -z "${installed}" ]]; then
        return 1
    fi

    local preferred
    preferred="$(default_avd_label_for_target "${target}")"
    if [[ -n "${preferred}" ]] && printf '%s\n' "${installed}" | grep -Fxq "${preferred}"; then
        echo "${preferred}"
        return 0
    fi

    local fallback=""
    case "${target}" in
        phone)
            fallback="$(printf '%s\n' "${installed}" | grep -Eiv '(tablet|fold|tv|watch|wear|xr)' | head -n 1 || true)"
            if [[ -z "${fallback}" ]]; then
                fallback="$(printf '%s\n' "${installed}" | head -n 1 || true)"
            fi
            ;;
        tablet)
            fallback="$(printf '%s\n' "${installed}" | grep -Ei 'tablet' | head -n 1 || true)"
            ;;
        fold)
            fallback="$(printf '%s\n' "${installed}" | grep -Ei 'fold' | head -n 1 || true)"
            ;;
        tv)
            fallback="$(printf '%s\n' "${installed}" | grep -Ei '(^|[_-])tv($|[_-])|television|leanback' | head -n 1 || true)"
            ;;
        watch)
            fallback="$(printf '%s\n' "${installed}" | grep -Ei 'watch|wear' | head -n 1 || true)"
            ;;
        xr)
            fallback="$(printf '%s\n' "${installed}" | grep -Ei '(^|[_-])xr($|[_-])|xr' | head -n 1 || true)"
            ;;
    esac

    if [[ -n "${fallback}" ]]; then
        echo "${fallback}"
        return 0
    fi
    return 1
}

avd_name_for_serial() {
    local serial="$1"
    if [[ "${serial}" != emulator-* ]]; then
        return 1
    fi
    adb -s "${serial}" emu avd name 2>/dev/null | tr -d '\r' | head -n 1 || true
}

find_running_serial_for_avd() {
    local wanted_avd="$1"
    if ! command -v adb >/dev/null 2>&1; then
        return 1
    fi

    local serial
    while IFS= read -r serial; do
        [[ -z "${serial}" ]] && continue
        local running_avd
        running_avd="$(avd_name_for_serial "${serial}" || true)"
        if [[ "${running_avd}" == "${wanted_avd}" ]]; then
            echo "${serial}"
            return 0
        fi
    done < <(adb devices | awk 'NR>1 && $2=="device" {print $1}')

    return 1
}

find_first_physical_serial() {
    if ! command -v adb >/dev/null 2>&1; then
        return 1
    fi
    local serial
    serial="$(adb devices | awk 'NR>1 && $2=="device" && $1 !~ /^emulator-/ {print $1}' | head -n 1 || true)"
    if [[ -n "${serial}" ]]; then
        echo "${serial}"
        return 0
    fi
    return 1
}

wait_for_wear_ready() {
    local serial="$1"
    local tries=0
    while [[ "$(adb -s "${serial}" shell dumpsys window windows 2>/dev/null | grep -c "TrayInitializationOverlay" || true)" != "0" ]]; do
        if [[ "${tries}" -eq 0 ]]; then
            echo "Waiting for Wear OS home tray initialization overlay to clear..."
        fi
        tries=$((tries + 1))
        if [[ "${tries}" -gt 25 ]]; then
            break
        fi
        sleep 2
    done
}

wait_for_serial_boot() {
    local serial="$1"
    local target="${2:-}"
    echo "Waiting for '${serial}' to finish booting..."
    adb -s "${serial}" wait-for-device
    local tries=0
    while [[ "$(adb -s "${serial}" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" != "1" ]]; do
        tries=$((tries + 1))
        if [[ "${tries}" -gt 120 ]]; then
            echo "Timed out waiting for Android device '${serial}' boot completion." >&2
            exit 1
        fi
        sleep 2
    done
    adb -s "${serial}" shell input keyevent 82 >/dev/null 2>&1 || true
    if [[ "${target}" == "watch" ]]; then
        wait_for_wear_ready "${serial}"
    fi
}

ensure_target_device_running() {
    local target="$1"
    local avd_override="${2:-}"

    if ! command -v adb >/dev/null 2>&1; then
        echo "Error: 'adb' not found. Ensure Android SDK platform-tools are installed in ~/Library/Android/sdk." >&2
        exit 1
    fi

    local avd_name=""
    if [[ -n "${avd_override}" ]]; then
        avd_name="${avd_override}"
    else
        avd_name="$(resolve_avd_for_target "${target}" || true)"
    fi

    if [[ -n "${avd_name}" ]]; then
        local existing_serial
        existing_serial="$(find_running_serial_for_avd "${avd_name}" || true)"
        if [[ -n "${existing_serial}" ]]; then
            echo "Using running ${target} emulator '${avd_name}' (${existing_serial})." >&2
            echo "${existing_serial}"
            return 0
        fi
    fi

    # Fallback to a connected physical Android phone if 'phone' was requested and no AVD is configured.
    if [[ "${target}" == "phone" && -z "${avd_override}" && -z "${avd_name}" ]]; then
        local physical_serial
        physical_serial="$(find_first_physical_serial || true)"
        if [[ -n "${physical_serial}" ]]; then
            echo "Using connected physical Android device: ${physical_serial}" >&2
            echo "${physical_serial}"
            return 0
        fi
    fi

    if ! command -v emulator >/dev/null 2>&1; then
        echo "Error: 'emulator' binary is not available in Android SDK." >&2
        exit 1
    fi

    if [[ -z "${avd_name}" ]] || ! avd_exists "${avd_name}"; then
        local expected_avd
        expected_avd="${avd_override:-$(default_avd_label_for_target "${target}")}"
        echo "Error: No AVD found for target '${target}' (expected '${expected_avd}')." >&2
        echo "Create an AVD named '${expected_avd}' in Android Studio Device Manager or pass --avd <name>." >&2
        echo "Run './scripts/run-showcase.sh list' to inspect installed AVDs and connected devices." >&2
        exit 1
    fi

    local log_file="/tmp/fyre-jetpack-emulator-${avd_name}.log"
    echo "Booting ${target} AVD '${avd_name}' (log: ${log_file})..." >&2
    nohup emulator -avd "${avd_name}" -no-snapshot-save >"${log_file}" 2>&1 &

    local booted_serial=""
    local tries=0
    while [[ -z "${booted_serial}" ]]; do
        booted_serial="$(find_running_serial_for_avd "${avd_name}" || true)"
        if [[ -n "${booted_serial}" ]]; then
            break
        fi
        tries=$((tries + 1))
        if [[ "${tries}" -gt 90 ]]; then
            echo "Timed out waiting for AVD '${avd_name}' to register with ADB (see ${log_file})." >&2
            exit 1
        fi
        sleep 2
    done

    wait_for_serial_boot "${booted_serial}" "${target}" >&2
    echo "${booted_serial}"
}

list_targets_and_devices() {
    echo "=== Supported Fyre Jetpack Targets ==="
    printf "  %-8s %-12s %-16s %s\n" "TARGET" "MODULE" "PREFERRED AVD" "STATUS"
    local target
    for target in phone tablet fold tv watch xr; do
        local module=":app"
        if [[ "${target}" == "watch" ]]; then
            module=":app-wear"
        fi
        local preferred
        preferred="$(default_avd_label_for_target "${target}")"
        local resolved
        resolved="$(resolve_avd_for_target "${target}" || true)"
        local status="missing AVD"
        if [[ -n "${resolved}" ]]; then
            local running_serial
            running_serial="$(find_running_serial_for_avd "${resolved}" || true)"
            if [[ -n "${running_serial}" ]]; then
                status="running (${resolved} @ ${running_serial})"
            else
                status="ready (${resolved})"
            fi
        fi
        printf "  %-8s %-12s %-16s %s\n" "${target}" "${module}" "${preferred}" "${status}"
    done

    echo ""
    echo "=== Installed Android Virtual Devices (AVDs) ==="
    local avds
    avds="$(list_installed_avds)"
    if [[ -n "${avds}" ]]; then
        printf '%s\n' "${avds}" | sed 's/^/  /'
    else
        echo "  (none)"
    fi

    echo ""
    echo "=== Active ADB Devices ==="
    if command -v adb >/dev/null 2>&1; then
        local found_any=0
        local line
        while IFS= read -r line; do
            [[ -z "${line}" ]] && continue
            found_any=1
            local serial state rest
            serial="$(printf '%s' "${line}" | awk '{print $1}')"
            state="$(printf '%s' "${line}" | awk '{print $2}')"
            rest="$(printf '%s' "${line}" | awk '{$1=""; $2=""; sub(/^[[:space:]]+/, ""); print}')"
            local avd_tag=""
            if [[ "${state}" == "device" && "${serial}" == emulator-* ]]; then
                local avd
                avd="$(avd_name_for_serial "${serial}" || true)"
                if [[ -n "${avd}" ]]; then
                    avd_tag=" [avd:${avd}]"
                fi
            fi
            echo "  ${serial}  ${state}${avd_tag}  ${rest}"
        done < <(adb devices -l | awk 'NR>1 && NF>0')
        if [[ "${found_any}" -eq 0 ]]; then
            echo "  (none)"
        fi
    else
        echo "  (adb not found)"
    fi
}

launch_target() {
    local target="$1"
    shift

    local route_arg=""
    local avd_override=""
    local skip_build="${FYRE_SHOWCASE_NO_BUILD:-0}"

    while [[ $# -gt 0 ]]; do
        case "$1" in
            --route)
                route_arg="${2:-}"
                shift 2
                ;;
            --route=*)
                route_arg="${1#--route=}"
                shift
                ;;
            --avd)
                avd_override="${2:-}"
                shift 2
                ;;
            --avd=*)
                avd_override="${1#--avd=}"
                shift
                ;;
            --no-build)
                skip_build="1"
                shift
                ;;
            *)
                echo "Unknown option for '${target}': $1" >&2
                usage
                exit 1
                ;;
        esac
    done

    local gradle_task=":app:assembleDebug"
    local apk_path="${MAIN_APK_PATH}"
    local app_package="${MAIN_PACKAGE}"
    local activity_name="${MAIN_ACTIVITY}"

    if [[ "${target}" == "watch" ]]; then
        gradle_task=":app-wear:assembleDebug"
        apk_path="${WEAR_APK_PATH}"
        app_package="${WEAR_PACKAGE}"
        activity_name="${WEAR_ACTIVITY}"
    fi

    if [[ "${skip_build}" == "1" && -f "${apk_path}" ]]; then
        echo "Reusing existing APK: ${apk_path}"
    else
        run_gradle "${gradle_task}"
    fi

    local serial
    serial="$(ensure_target_device_running "${target}" "${avd_override}")"

    if [[ "${target}" == "watch" ]]; then
        wait_for_wear_ready "${serial}"
    fi

    echo "Installing ${apk_path} on ${serial}..."
    adb -s "${serial}" install -r "${apk_path}"

    if [[ -n "${route_arg}" ]]; then
        echo "Launching ${app_package}/${activity_name} on ${serial} with route=${route_arg}..."
        adb -s "${serial}" shell am start -W --activity-single-top -n "${app_package}/${activity_name}" --es route "${route_arg}"
    else
        echo "Launching ${app_package}/${activity_name} on ${serial}..."
        adb -s "${serial}" shell am start -W --activity-single-top -n "${app_package}/${activity_name}"
    fi
}

launch_multi_targets() {
    local targets=()
    local route_arg=""
    local skip_build="${FYRE_SHOWCASE_NO_BUILD:-0}"

    while [[ $# -gt 0 ]]; do
        case "$1" in
            --route)
                route_arg="${2:-}"
                shift 2
                ;;
            --route=*)
                route_arg="${1#--route=}"
                shift
                ;;
            --no-build)
                skip_build="1"
                shift
                ;;
            phone|tablet|fold|tv|watch|xr)
                targets+=("$1")
                shift
                ;;
            emulator)
                targets+=("phone")
                shift
                ;;
            *)
                echo "Unknown target or option for 'multi': $1" >&2
                usage
                exit 1
                ;;
        esac
    done

    if [[ "${#targets[@]}" -eq 0 ]]; then
        targets=(phone tablet fold tv watch xr)
    fi

    local need_main=0
    local need_wear=0
    local t
    for t in "${targets[@]}"; do
        if [[ "${t}" == "watch" ]]; then
            need_wear=1
        else
            need_main=1
        fi
    done

    if [[ "${skip_build}" != "1" ]]; then
        local gradle_tasks=()
        if [[ "${need_main}" -eq 1 ]]; then
            gradle_tasks+=(":app:assembleDebug")
        fi
        if [[ "${need_wear}" -eq 1 ]]; then
            gradle_tasks+=(":app-wear:assembleDebug")
        fi
        if [[ "${#gradle_tasks[@]}" -gt 0 ]]; then
            run_gradle "${gradle_tasks[@]}"
        fi
    fi

    for t in "${targets[@]}"; do
        echo "=== Launching target: ${t} ==="
        if [[ -n "${route_arg}" ]]; then
            launch_target "${t}" --no-build --route "${route_arg}"
        else
            launch_target "${t}" --no-build
        fi
    done
}

COMMAND="${1:-}"
if [[ -z "${COMMAND}" || "${COMMAND}" == "-h" || "${COMMAND}" == "--help" || "${COMMAND}" == "help" ]]; then
    usage
    exit 0
fi
shift

case "${COMMAND}" in
    list)
        list_targets_and_devices
        ;;

    test)
        run_gradle test
        ;;

    build)
        run_gradle :app:assembleDebug :app-wear:assembleDebug
        echo "Built APKs:"
        echo "  Phone/Tablet/Fold/TV/XR: ${MAIN_APK_PATH}"
        echo "  Wear OS Watch:           ${WEAR_APK_PATH}"
        ;;

    emulator|phone)
        launch_target "phone" "$@"
        ;;

    tablet|fold|tv|watch|xr)
        launch_target "${COMMAND}" "$@"
        ;;

    multi)
        launch_multi_targets "$@"
        ;;

    *)
        echo "Unknown command: ${COMMAND}" >&2
        usage
        exit 1
        ;;
esac
