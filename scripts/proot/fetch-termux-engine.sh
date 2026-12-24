#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$(readlink -f "$0")")/../.." && pwd)"
LOCK_FILE="$ROOT_DIR/scripts/proot/runtime.lock.json"
REPOSITORY="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["repository"])' "$LOCK_FILE")"
WORK_DIR="$(mktemp -d)"
JNI_DIR="$ROOT_DIR/app/src/main/jniLibs/arm64-v8a"
LICENSE_DIR="$ROOT_DIR/app/src/main/assets/third-party-licenses"
PROVENANCE_DIR="$ROOT_DIR/app/build/proot-runtime"

cleanup() { rm -rf "$WORK_DIR"; }
trap cleanup EXIT

for tool in curl python3 dpkg-deb readelf patchelf sha256sum; do
    command -v "$tool" >/dev/null 2>&1 || { echo "Missing required tool: $tool" >&2; exit 1; }
done

mkdir -p "$JNI_DIR" "$LICENSE_DIR" "$PROVENANCE_DIR"

LOCK_JSON="$(cat "$LOCK_FILE")"
PROOT_VERSION="$(python3 -c 'import json,sys; print(json.load(sys.stdin)["packages"]["proot"]["version"])' <<<"$LOCK_JSON")"
TALLOC_VERSION="$(python3 -c 'import json,sys; print(json.load(sys.stdin)["packages"]["libtalloc"]["version"])' <<<"$LOCK_JSON")"
SHMEM_VERSION="$(python3 -c 'import json,sys; print(json.load(sys.stdin)["packages"]["libandroid-shmem"]["version"])' <<<"$LOCK_JSON")"

echo "Fetching official Termux ARM64 package index..."
INDEX_FILE=""
for candidate in Packages.xz Packages.gz Packages; do
    target="$WORK_DIR/$candidate"
    if curl --fail --silent --show-error --location --retry 3 \
        "$REPOSITORY/dists/stable/main/binary-aarch64/$candidate" \
        --output "$target"; then
        INDEX_FILE="$target"
        break
    fi
done
[[ -n "$INDEX_FILE" ]] || { echo "Could not download Termux package index." >&2; exit 1; }

case "$INDEX_FILE" in
    *.xz) xz -dc "$INDEX_FILE" > "$WORK_DIR/Packages" ;;
    *.gz) gzip -dc "$INDEX_FILE" > "$WORK_DIR/Packages" ;;
    *) cp "$INDEX_FILE" "$WORK_DIR/Packages" ;;
esac

package_metadata() {
    local package_name="$1"
    local package_version="$2"
    python3 - "$WORK_DIR/Packages" "$package_name" "$package_version" <<'PY'
import re
import sys

index_path, wanted_name, wanted_version = sys.argv[1:]
with open(index_path, "r", encoding="utf-8", errors="replace") as source:
    paragraphs = source.read().split("\n\n")

for paragraph in paragraphs:
    fields = {}
    for line in paragraph.splitlines():
        if line and not line[0].isspace() and ": " in line:
            key, value = line.split(": ", 1)
            fields[key] = value
    if fields.get("Package") == wanted_name and fields.get("Version") == wanted_version:
        filename = fields.get("Filename", "")
        digest = fields.get("SHA256", "")
        size = fields.get("Size", "")
        if not filename or not digest or not size:
            raise SystemExit(f"Incomplete metadata for {wanted_name} {wanted_version}")
        if not re.fullmatch(r"[a-fA-F0-9]{64}", digest):
            raise SystemExit(f"Invalid SHA-256 for {wanted_name}")
        print(filename)
        print(digest.lower())
        print(size)
        raise SystemExit(0)

raise SystemExit(f"{wanted_name} {wanted_version} not found in Termux package index")
PY
}

download_package() {
    local name="$1"
    local version="$2"
    local metadata
    metadata="$(package_metadata "$name" "$version")"
    local filename digest size
    filename="$(sed -n '1p' <<<"$metadata")"
    digest="$(sed -n '2p' <<<"$metadata")"
    size="$(sed -n '3p' <<<"$metadata")"
    local archive="$WORK_DIR/${name}.deb"

    echo "Downloading $name $version..."
    curl --fail --silent --show-error --location --retry 3 \
        "$REPOSITORY/$filename" --output "$archive"

    local actual_size actual_digest
    actual_size="$(wc -c < "$archive" | tr -d ' ')"
    actual_digest="$(sha256sum "$archive" | awk '{print $1}')"
    [[ "$actual_size" == "$size" ]] || { echo "Package size mismatch: $name" >&2; exit 1; }
    [[ "$actual_digest" == "$digest" ]] || { echo "Package SHA-256 mismatch: $name" >&2; exit 1; }

    mkdir -p "$WORK_DIR/unpacked-$name"
    dpkg-deb -x "$archive" "$WORK_DIR/unpacked-$name"
    printf '%s\n%s\n%s\n' "$filename" "$digest" "$size" > "$WORK_DIR/$name.metadata"
}

download_package proot "$PROOT_VERSION"
download_package libtalloc "$TALLOC_VERSION"
download_package libandroid-shmem "$SHMEM_VERSION"

find_file() {
    local root="$1"
    local pattern="$2"
    find "$root" -type f -name "$pattern" -print -quit
}

PROOT_BIN="$(find_file "$WORK_DIR/unpacked-proot" proot)"
PROOT_LOADER="$(find "$WORK_DIR/unpacked-proot" -type f -path '*/libexec/proot/loader' -print -quit)"
TALLOC_LIB="$(find "$WORK_DIR/unpacked-libtalloc" -type f -name 'libtalloc.so.*' -print -quit)"
SHMEM_LIB="$(find_file "$WORK_DIR/unpacked-libandroid-shmem" libandroid-shmem.so)"

for item in "$PROOT_BIN" "$PROOT_LOADER" "$TALLOC_LIB" "$SHMEM_LIB"; do
    [[ -n "$item" && -f "$item" ]] || { echo "A required file was not found in Termux packages." >&2; exit 1; }
done

rm -f "$JNI_DIR"/libproot.so "$JNI_DIR"/libproot-loader.so \
    "$JNI_DIR"/libtalloc.so "$JNI_DIR"/libandroid-shmem.so

install -m 0755 "$PROOT_BIN" "$JNI_DIR/libproot.so"
install -m 0755 "$PROOT_LOADER" "$JNI_DIR/libproot-loader.so"
install -m 0644 "$TALLOC_LIB" "$JNI_DIR/libtalloc.so"
install -m 0644 "$SHMEM_LIB" "$JNI_DIR/libandroid-shmem.so"

# Termux's talloc package exports a versioned SONAME. Give the bundled
# dependency a plain .so filename for Android packaging and rewrite only the
# PRoot DT_NEEDED entry. The library contents remain unchanged.
while IFS= read -r needed; do
    case "$needed" in
        libtalloc.so.*) patchelf --replace-needed "$needed" libtalloc.so "$JNI_DIR/libproot.so" ;;
    esac
done < <(patchelf --print-needed "$JNI_DIR/libproot.so")
patchelf --set-rpath '$ORIGIN' "$JNI_DIR/libproot.so"

for native_file in "$JNI_DIR"/libproot.so "$JNI_DIR"/libproot-loader.so \
    "$JNI_DIR"/libtalloc.so "$JNI_DIR"/libandroid-shmem.so; do
    readelf -h "$native_file" | grep -q 'AArch64' || {
        echo "Not an AArch64 binary: $native_file" >&2
        exit 1
    }
done

copy_copyright() {
    local package="$1"
    local destination="$2"
    local source
    source="$(find "$WORK_DIR/unpacked-$package" -type f \
        \( -path "*/share/doc/$package/copyright" -o -path "*/share/doc/$package/LICENSE" \) \
        -print -quit)"
    if [[ -n "$source" ]]; then
        install -m 0644 "$source" "$LICENSE_DIR/$destination"
    else
        echo "No package copyright notice found for $package." >&2
        exit 1
    fi
}
copy_copyright proot PROOT-COPYRIGHT
copy_copyright libtalloc LIBTALLOC-COPYRIGHT
copy_copyright libandroid-shmem LIBANDROID-SHMEM-COPYRIGHT

python3 - "$WORK_DIR" "$JNI_DIR" "$PROVENANCE_DIR/provenance.json" "$REPOSITORY" <<'PY'
import hashlib
import json
import os
import sys

work, native_dir, output, repository = sys.argv[1:]
packages = {}
for name in ("proot", "libtalloc", "libandroid-shmem"):
    with open(os.path.join(work, name + ".metadata"), encoding="utf-8") as source:
        filename, digest, size = source.read().splitlines()
    packages[name] = {"filename": filename, "sha256": digest, "size": int(size)}

files = {}
for name in ("libproot.so", "libproot-loader.so", "libtalloc.so", "libandroid-shmem.so"):
    path = os.path.join(native_dir, name)
    hasher = hashlib.sha256()
    with open(path, "rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            hasher.update(block)
    files[name] = {"sha256": hasher.hexdigest(), "size": os.path.getsize(path)}

document = {
    "architecture": "arm64-v8a",
    "sourceRepository": repository,
    "packages": packages,
    "nativeFiles": files,
}
os.makedirs(os.path.dirname(output), exist_ok=True)
with open(output, "w", encoding="utf-8") as target:
    json.dump(document, target, indent=2)
    target.write("\n")
PY

echo "Verified Termux PRoot engine files prepared in:"
echo "  $JNI_DIR"
echo "Package provenance:"
echo "  $PROVENANCE_DIR/provenance.json"
