#!/usr/bin/env bash
# Package the Windows desktop app: the release Rust bridge (whisper.cpp inside, AVX2 baseline) goes into
# app/desktop/build/native/windows (the app's resources folder), then Compose builds the app with its own runtime and
# the MSI. Before the MSI, the packaged app runs once with --check (no window): the bridge must load from where the
# installer puts it. Output: app/desktop/build/compose/binaries/main/msi/Graba-<version>.msi
set -euo pipefail
cd "$(dirname "$0")/.."
cmd //c "scripts\with-msvc.bat cargo build -q --release -p gr-ffi"
out=app/desktop/build/native/windows
rm -rf "$out"
mkdir -p "$out"
cp target/release/gr_ffi.dll "$out/"
(cd app && ./gradlew -q --no-daemon :desktop:createDistributable)
exe=app/desktop/build/compose/binaries/main/app/Graba/Graba.exe
"$exe" --check || { echo "the packaged app did not load its bridge"; exit 1; }
echo "packaged app check: ok"
(cd app && ./gradlew -q --no-daemon :desktop:packageMsi)
ls app/desktop/build/compose/binaries/main/msi/
