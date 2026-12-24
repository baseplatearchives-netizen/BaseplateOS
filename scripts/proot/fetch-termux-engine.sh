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

for tool in curl python3 dpkg-deb readelf patchelf sha256sum gpgv; do
    command -v "$tool" >/dev/null 2>&1 || { echo "Missing required tool: $tool" >&2; exit 1; }
done

mkdir -p "$JNI_DIR" "$LICENSE_DIR" "$PROVENANCE_DIR"

LOCK_JSON="$(cat "$LOCK_FILE")"
PROOT_VERSION="$(python3 -c 'import json,sys; print(json.load(sys.stdin)["packages"]["proot"]["version"])' <<<"$LOCK_JSON")"
TALLOC_VERSION="$(python3 -c 'import json,sys; print(json.load(sys.stdin)["packages"]["libtalloc"]["version"])' <<<"$LOCK_JSON")"
SHMEM_VERSION="$(python3 -c 'import json,sys; print(json.load(sys.stdin)["packages"]["libandroid-shmem"]["version"])' <<<"$LOCK_JSON")"

echo "Fetching and verifying official Termux repository metadata..."
KEYRING_REPOSITORY="$(python3 -c 'import json,sys; print(json.load(sys.stdin)["termuxRepositoryKeyring"]["sourceRepository"])' <<<"$LOCK_JSON")"
KEYRING_COMMIT="$(python3 -c 'import json,sys; print(json.load(sys.stdin)["termuxRepositoryKeyring"]["sourceCommit"])' <<<"$LOCK_JSON")"
[[ "$KEYRING_COMMIT" =~ ^[a-fA-F0-9]{40}$ ]] || {
    echo "Invalid pinned Termux keyring source commit." >&2
    exit 1
}
KEYRING_DIR="$WORK_DIR/termux-keyring"
GNUPG_HOME="$WORK_DIR/gnupg"
mkdir -m 700 -p "$KEYRING_DIR" "$GNUPG_HOME"

KEYRING_ARGS=()
while IFS=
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

for license_file in \
    PROOT-COPYING-GPL-2.0.txt \
    LIBTALLOC-GPL-3.0.txt \
    LIBANDROID-SHMEM-BSD-3-Clause.txt; do
    [[ -s "$LICENSE_DIR/$license_file" ]] || {
        echo "Required third-party license file is missing: $license_file" >&2
        exit 1
    }
done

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
\t' read -r key_file expected_blob_sha; do
    [[ "$key_file" =~ ^[a-z0-9-]+\.gpg$ ]] || {
        echo "Invalid Termux keyring filename in runtime.lock.json." >&2
        exit 1
    }
    [[ "$expected_blob_sha" =~ ^[a-fA-F0-9]{40}$ ]] || {
        echo "Invalid Termux keyring Git blob ID in runtime.lock.json." >&2
        exit 1
    }

    key_path="$KEYRING_DIR/$key_file"
    curl --fail --silent --show-error --location --retry 3 \
        "https://raw.githubusercontent.com/$KEYRING_REPOSITORY/$KEYRING_COMMIT/packages/termux-keyring/$key_file" \
        --output "$key_path"

    python3 - "$key_path" "$expected_blob_sha" <<'PY'
import hashlib
import pathlib
import sys

path = pathlib.Path(sys.argv[1])
expected = sys.argv[2].lower()
data = path.read_bytes()
git_object = b"blob " + str(len(data)).encode("ascii") + b"\0" + data
actual = hashlib.sha1(git_object).hexdigest()
if actual != expected:
    raise SystemExit(f"Pinned Termux keyring object mismatch: {path.name}")
PY
    KEYRING_ARGS+=(--keyring "$key_path")
done < <(python3 - "$LOCK_FILE" <<'PY'
import json
import sys

lock = json.load(open(sys.argv[1], encoding="utf-8"))
keys = lock["termuxRepositoryKeyring"]["keys"]
if not keys:
    raise SystemExit("No Termux repository signing keys are pinned.")
for item in keys:
    print(item["file"] + "\t" + item["gitBlobSha"])
PY
)

curl --fail --silent --show-error --location --retry 3 --max-filesize 8388608 \
    "$REPOSITORY/dists/stable/InRelease" --output "$WORK_DIR/InRelease"

echo "Verifying Termux InRelease signature..."
gpgv --homedir "$GNUPG_HOME" "${KEYRING_ARGS[@]}" "$WORK_DIR/InRelease"

# Extract the clear-signed Release payload only after gpgv has accepted it.
python3 - "$WORK_DIR/InRelease" "$WORK_DIR/Release" <<'PY'
import pathlib
import sys

source = pathlib.Path(sys.argv[1]).read_text(encoding="utf-8")
lines = source.splitlines()
if not lines or lines[0].strip() != "-----BEGIN PGP SIGNED MESSAGE-----":
    raise SystemExit("Termux InRelease is not an OpenPGP clear-signed document.")
try:
    header_end = lines.index("")
    signature_start = lines.index("-----BEGIN PGP SIGNATURE-----")
except ValueError as error:
    raise SystemExit("Malformed Termux InRelease document.") from error
if signature_start <= header_end:
    raise SystemExit("Malformed Termux InRelease payload.")
payload = [line[2:] if line.startswith("- ") else line for line in lines[header_end + 1:signature_start]]
pathlib.Path(sys.argv[2]).write_text("\n".join(payload) + "\n", encoding="utf-8")
PY

INDEX_INFO="$(python3 - "$WORK_DIR/Release" <<'PY'
import re
import sys

release = open(sys.argv[1], encoding="utf-8").read().splitlines()
entries = {}
in_sha256 = False
for line in release:
    if line.strip() == "SHA256:":
        in_sha256 = True
        continue
    if in_sha256:
        if not line.startswith((" ", "\t")):
            break
        fields = line.split()
        if len(fields) == 3:
            digest, size, name = fields
            if re.fullmatch(r"[a-fA-F0-9]{64}", digest) and size.isdigit():
                entries[name] = (digest.lower(), int(size))

for name in (
    "main/binary-aarch64/Packages.xz",
    "main/binary-aarch64/Packages.gz",
    "main/binary-aarch64/Packages",
):
    if name in entries:
        digest, size = entries[name]
        print(name, digest, size)
        break
else:
    raise SystemExit("Signed Termux Release does not list an ARM64 package index.")
PY
)"
read -r INDEX_PATH INDEX_DIGEST INDEX_SIZE <<<"$INDEX_INFO"
[[ "$INDEX_PATH" =~ ^main/binary-aarch64/Packages(\.xz|\.gz)?$ ]] || {
    echo "Unexpected Termux package index path." >&2
    exit 1
}
[[ "$INDEX_DIGEST" =~ ^[a-fA-F0-9]{64}$ && "$INDEX_SIZE" =~ ^[0-9]+$ ]] || {
    echo "Invalid signed Termux package index metadata." >&2
    exit 1
}

INDEX_DOWNLOAD="$WORK_DIR/$(basename "$INDEX_PATH")"
curl --fail --silent --show-error --location --retry 3 --max-filesize "$INDEX_SIZE" \
    "$REPOSITORY/dists/stable/$INDEX_PATH" --output "$INDEX_DOWNLOAD"

ACTUAL_INDEX_SIZE="$(wc -c < "$INDEX_DOWNLOAD" | tr -d ' ')"
ACTUAL_INDEX_DIGEST="$(sha256sum "$INDEX_DOWNLOAD" | awk '{print $1}')"
[[ "$ACTUAL_INDEX_SIZE" == "$INDEX_SIZE" ]] || {
    echo "Termux package index size does not match signed Release metadata." >&2
    exit 1
}
[[ "$ACTUAL_INDEX_DIGEST" == "$INDEX_DIGEST" ]] || {
    echo "Termux package index SHA-256 does not match signed Release metadata." >&2
    exit 1
}

case "$INDEX_DOWNLOAD" in
    *.xz) xz -dc "$INDEX_DOWNLOAD" > "$WORK_DIR/Packages" ;;
    *.gz) gzip -dc "$INDEX_DOWNLOAD" > "$WORK_DIR/Packages" ;;
    *) cp "$INDEX_DOWNLOAD" "$WORK_DIR/Packages" ;;
esac

echo "Termux repository signature and package-index digest verified."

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

for license_file in \
    PROOT-COPYING-GPL-2.0.txt \
    LIBTALLOC-GPL-3.0.txt \
    LIBANDROID-SHMEM-BSD-3-Clause.txt; do
    [[ -s "$LICENSE_DIR/$license_file" ]] || {
        echo "Required third-party license file is missing: $license_file" >&2
        exit 1
    }
done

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
