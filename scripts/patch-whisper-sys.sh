#!/bin/bash
# vendor/whisper-rs-sys: whisper-rs-sys 0.15.0 (crates.io, Unlicense; whisper.cpp inside is MIT) with one line
# changed in build.rs: it adds MSVC's "/utf-8" flag and links advapi32 when the BUILD machine is Windows
# (cfg!(target_os = "windows") in a build script), which breaks cross-building for Android from Windows. The
# patched line checks the target instead. Cargo.toml's [patch.crates-io] points at this copy.
set -euo pipefail
cd "$(dirname "$0")/.."
SRC=$(ls -d ~/.cargo/registry/src/*/whisper-rs-sys-0.15.0 2>/dev/null | head -1)
if [ -z "$SRC" ]; then
  cargo fetch -q 2>/dev/null || true
  (cd /tmp && cargo download --help >/dev/null 2>&1) || true
  SRC=$(ls -d ~/.cargo/registry/src/*/whisper-rs-sys-0.15.0 | head -1)
fi
rm -rf vendor/whisper-rs-sys
mkdir -p vendor
cp -r "$SRC" vendor/whisper-rs-sys
B=vendor/whisper-rs-sys/build.rs
grep -q 'if cfg!(target_os = "windows") {' "$B" || { echo "build.rs changed upstream: check the patch"; exit 1; }
sed -i 's/if cfg!(target_os = "windows") {/if target.contains("windows") {/' "$B"
grep -c 'target.contains("windows")' "$B"
