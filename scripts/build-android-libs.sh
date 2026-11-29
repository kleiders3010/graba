#!/bin/bash
# Build the Rust bridge with whisper.cpp inside (libgr_ffi.so) for real devices (arm64-v8a) and the emulator
# (x86_64), then regenerate the Kotlin bindings from the desktop build.
# whisper.cpp is C++ built by cmake: Ninja + the NDK's own toolchain file; bindgen gets the NDK sysroot.
# CPU baseline: plain armv8-a (NEON) so phones without dotprod don't crash; x86_64 baseline SSE4.2 for the emulator.
set -euo pipefail
cd "$(dirname "$0")/.."
NDK_W="$(cygpath -m ~/AppData/Local/Android/Sdk/ndk/29.0.14206865)"
export ANDROID_NDK_HOME="$NDK_W"
VS="/c/Program Files/Microsoft Visual Studio/18/Community/Common7/IDE/CommonExtensions/Microsoft/CMake"
export PATH="$VS/CMake/bin:$VS/Ninja:$PATH"
export CMAKE_GENERATOR=Ninja
# CMake's own Android support (CMAKE_ANDROID_*): whisper-rs-sys passes only CMAKE_* / GGML_* to cmake, so the
# NDK toolchain file would never see ANDROID_ABI and fall back to 32-bit ARM
export LIBCLANG_PATH="$NDK_W/toolchains/llvm/prebuilt/windows-x86_64/bin"
# cargo-ndk sets bindgen's per-target args itself (sysroot); clang's own headers come in through CPATH
export CPATH="$NDK_W/toolchains/llvm/prebuilt/windows-x86_64/lib/clang/21/include"
export CMAKE_C_FLAGS_RELEASE="-O3 -DNDEBUG"
export CMAKE_CXX_FLAGS_RELEASE="-O3 -DNDEBUG"
export GGML_NATIVE=OFF GGML_OPENMP=OFF
export CARGO_INCREMENTAL=0
OUT=app/android/src/main/jniLibs
rm -rf "$OUT"
for abi in arm64-v8a x86_64; do
  case $abi in
    arm64-v8a) export ANDROID_ABI=arm64-v8a CMAKE_ANDROID_ARCH_ABI=arm64-v8a GGML_CPU_ARM_ARCH=armv8-a ;;
    x86_64) export ANDROID_ABI=x86_64 CMAKE_ANDROID_ARCH_ABI=x86_64; unset GGML_CPU_ARM_ARCH ;;
  esac
  export CMAKE_ANDROID_NDK="$NDK_W" ANDROID_PLATFORM=android-26 CMAKE_SYSTEM_VERSION=26
  cargo ndk -t "$abi" -P 26 -o "$OUT" build --release -p gr-ffi
done
# APP-RULE 193: only our own library goes in the app
# whisper.cpp is C++: libgr_ffi.so needs the NDK's libc++_shared.so next to it
find "$OUT" -name '*.so' ! -name libgr_ffi.so -delete
LIBS="$NDK_W/toolchains/llvm/prebuilt/windows-x86_64/sysroot/usr/lib"
cp "$LIBS/aarch64-linux-android/libc++_shared.so" "$OUT/arm64-v8a/"
cp "$LIBS/x86_64-linux-android/libc++_shared.so" "$OUT/x86_64/"
for abi in arm64-v8a x86_64; do
  got=$(ls "$OUT/$abi" | sort | tr '\n' ' ')
  [ "$got" = "libc++_shared.so libgr_ffi.so " ] || { echo "unexpected libraries in $OUT/$abi: $got"; exit 1; }
done
# the desktop build and the bindings generator both need the MSVC setup (bindgen reruns when its env changes)
cmd //c "scripts\\with-msvc.bat cargo build -p gr-ffi --features bindgen"
cmd //c "scripts\\with-msvc.bat cargo run -q -p gr-ffi --features bindgen --bin uniffi-bindgen -- generate --library target/debug/gr_ffi.dll --language kotlin --out-dir target/uniffi-kotlin --no-format"
mkdir -p app/shared/src/com/jurisgames/graba/core
cp target/uniffi-kotlin/com/jurisgames/graba/core/gr_ffi.kt app/shared/src/com/jurisgames/graba/core/gr_ffi.kt
ls -la "$OUT"/*/
