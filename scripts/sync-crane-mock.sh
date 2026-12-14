#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"

if [[ -n "${CRANE_MOCK_DIST:-}" ]]; then
    DIST_DIR="$CRANE_MOCK_DIST"
elif [[ -d "$REPO_ROOT/../../crane-mock/dist" ]]; then
    DIST_DIR="$(cd "$REPO_ROOT/../../crane-mock/dist" && pwd)"
elif [[ -d "$REPO_ROOT/../../../crane-mock/dist" ]]; then
    DIST_DIR="$(cd "$REPO_ROOT/../../../crane-mock/dist" && pwd)"
elif [[ -d "$REPO_ROOT/../crane-mock/dist" ]]; then
    DIST_DIR="$(cd "$REPO_ROOT/../crane-mock/dist" && pwd)"
else
    echo "error: crane-mock dist directory not found (checked ../../crane-mock/dist, ../../../crane-mock/dist, ../crane-mock/dist)" >&2
    echo "Set CRANE_MOCK_DIST=/path/to/crane-mock/dist or build crane-mock first." >&2
    exit 1
fi

CHECKSUMS_FILE="$DIST_DIR/SHA256SUMS"
if [[ ! -f "$CHECKSUMS_FILE" ]]; then
    echo "error: missing SHA256SUMS manifest at: $CHECKSUMS_FILE" >&2
    exit 1
fi

sha256_of() {
    local file="$1"
    if command -v shasum >/dev/null 2>&1; then
        shasum -a 256 "$file" | awk '{print $1}'
    elif command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$file" | awk '{print $1}'
    else
        echo "error: neither shasum nor sha256sum is installed" >&2
        exit 1
    fi
}

verify_and_copy_lib() {
    local rel_src="$1"
    local dst="$2"
    local src="$DIST_DIR/$rel_src"
    if [[ ! -f "$src" ]]; then
        echo "error: missing library: $src" >&2
        exit 1
    fi

    local expected_hash
    expected_hash="$(awk -v target="./$rel_src" -v alt="$rel_src" '$2 == target || $2 == alt { print $1; exit }' "$CHECKSUMS_FILE")"
    if [[ -z "$expected_hash" ]]; then
        echo "error: $rel_src is not listed in $CHECKSUMS_FILE" >&2
        exit 1
    fi

    local actual_hash
    actual_hash="$(sha256_of "$src")"
    if [[ "$actual_hash" != "$expected_hash" ]]; then
        echo "error: SHA-256 mismatch for $rel_src (expected $expected_hash, got $actual_hash)" >&2
        exit 1
    fi

    mkdir -p "$(dirname "$dst")"
    cp -f "$src" "$dst"
    echo "verified & synced: ${dst#$REPO_ROOT/} ($actual_hash)"
}

verify_elf_16kb_alignment() {
    local so_path="$1"
    if command -v python3 >/dev/null 2>&1; then
        python3 - "$so_path" <<'PY'
import struct, sys
path = sys.argv[1]
data = open(path, "rb").read()
if data[:4] != b"\x7fELF" or data[4] != 2:
    sys.exit(f"error: {path} is not a 64-bit ELF shared library")
e_phoff = struct.unpack_from("<Q", data, 32)[0]
e_phentsize = struct.unpack_from("<H", data, 54)[0]
e_phnum = struct.unpack_from("<H", data, 56)[0]
loads = []
for i in range(e_phnum):
    off = e_phoff + i * e_phentsize
    p_type, _, _, _, _, _, _, p_align = struct.unpack_from("<IIQQQQQQ", data, off)
    if p_type == 1:
        loads.append(p_align)
if not loads or any(a < 0x4000 or (a % 0x4000) != 0 for a in loads):
    sys.exit(f"error: {path} PT_LOAD alignment {[hex(a) for a in loads]} fails 16 KB (0x4000) requirement")
print(f"verified 16 KB ELF alignment: {path} -> {[hex(a) for a in loads]}")
PY
    fi
}

# Android JNI libraries bundled inside :fyre-jetpack AAR (automatically merged into :app, :app-wear, :fyre-starter)
verify_and_copy_lib "android/jniLibs/arm64-v8a/libcrane_mock.so" \
                    "$REPO_ROOT/fyre-jetpack/src/main/jniLibs/arm64-v8a/libcrane_mock.so"
verify_and_copy_lib "android/jniLibs/x86_64/libcrane_mock.so" \
                    "$REPO_ROOT/fyre-jetpack/src/main/jniLibs/x86_64/libcrane_mock.so"

verify_elf_16kb_alignment "$REPO_ROOT/fyre-jetpack/src/main/jniLibs/arm64-v8a/libcrane_mock.so"
verify_elf_16kb_alignment "$REPO_ROOT/fyre-jetpack/src/main/jniLibs/x86_64/libcrane_mock.so"

# Remove legacy duplicate jniLibs from app modules so :fyre-jetpack is the single source of truth
rm -rf "$REPO_ROOT/app/src/main/jniLibs" "$REPO_ROOT/app-wear/src/main/jniLibs"

# Host JVM JNI libraries for unit & Robolectric tests (all 4 desktop platforms)
verify_and_copy_lib "jvm/macos-arm64/libcrane_mock.dylib" \
                    "$REPO_ROOT/fyre-bridge/src/main/resources/native/macos-arm64/libcrane_mock.dylib"
verify_and_copy_lib "jvm/macos-x86_64/libcrane_mock.dylib" \
                    "$REPO_ROOT/fyre-bridge/src/main/resources/native/macos-x86_64/libcrane_mock.dylib"
verify_and_copy_lib "jvm/linux-x86_64/libcrane_mock.so" \
                    "$REPO_ROOT/fyre-bridge/src/main/resources/native/linux-x86_64/libcrane_mock.so"
verify_and_copy_lib "jvm/linux-aarch64/libcrane_mock.so" \
                    "$REPO_ROOT/fyre-bridge/src/main/resources/native/linux-aarch64/libcrane_mock.so"

echo "Done syncing crane-mock v0.3.0 JNI libraries from $DIST_DIR."
