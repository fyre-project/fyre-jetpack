#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
DIST_DIR="${CRANE_MOCK_DIST:-$REPO_ROOT/../crane-mock/dist}"

if [[ ! -d "$DIST_DIR" ]]; then
    echo "error: crane-mock dist directory not found at: $DIST_DIR" >&2
    echo "Set CRANE_MOCK_DIST=/path/to/crane-mock/dist or build ../crane-mock first." >&2
    exit 1
fi

copy_lib() {
    local src="$1"
    local dst="$2"
    if [[ ! -f "$src" ]]; then
        echo "error: missing library: $src" >&2
        exit 1
    fi
    mkdir -p "$(dirname "$dst")"
    cp -f "$src" "$dst"
    echo "synced: ${dst#$REPO_ROOT/}"
}

# Android JNI libraries (:app and :app-wear)
for app_dir in app app-wear; do
    copy_lib "$DIST_DIR/android/jniLibs/arm64-v8a/libcrane_mock.so" \
             "$REPO_ROOT/$app_dir/src/main/jniLibs/arm64-v8a/libcrane_mock.so"
    copy_lib "$DIST_DIR/android/jniLibs/x86_64/libcrane_mock.so" \
             "$REPO_ROOT/$app_dir/src/main/jniLibs/x86_64/libcrane_mock.so"
done

# Host JVM JNI libraries for unit & Robolectric tests
copy_lib "$DIST_DIR/jvm/macos-arm64/libcrane_mock.dylib" \
         "$REPO_ROOT/fyre-bridge/src/main/resources/native/macos-arm64/libcrane_mock.dylib"
copy_lib "$DIST_DIR/jvm/linux-x86_64/libcrane_mock.so" \
         "$REPO_ROOT/fyre-bridge/src/main/resources/native/linux-x86_64/libcrane_mock.so"
copy_lib "$DIST_DIR/jvm/linux-aarch64/libcrane_mock.so" \
         "$REPO_ROOT/fyre-bridge/src/main/resources/native/linux-aarch64/libcrane_mock.so"

echo "Done syncing crane-mock JNI libraries from $DIST_DIR."
