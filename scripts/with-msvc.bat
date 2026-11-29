@echo off
setlocal EnableDelayedExpansion
rem Runs a command with the MSVC + Windows SDK set up for whisper-rs-sys: bindgen runs the NDK's libclang, which
rem finds neither its own headers (stdbool.h) nor the Windows ones (stdio.h) and ignores INCLUDE, so every folder is
rem passed as -isystem. VS cmake goes on PATH. Usage: scripts\with-msvc.bat cargo build -p gr-ffi
set "PATH=%PATH%;C:\Program Files (x86)\Microsoft Visual Studio\Installer"
call "C:\Program Files\Microsoft Visual Studio\18\Community\VC\Auxiliary\Build\vcvars64.bat" >nul || exit /b 1
set "NDK=%LOCALAPPDATA%\Android\Sdk\ndk\29.0.14206865"
set "LIBCLANG_PATH=%NDK%\toolchains\llvm\prebuilt\windows-x86_64\bin"
set "A=-isystem "%NDK:\=/%/toolchains/llvm/prebuilt/windows-x86_64/lib/clang/21/include""
for %%i in ("%INCLUDE:;=" "%") do if not "%%~i"=="" set "A=!A! -isystem "%%~i""
set "BINDGEN_EXTRA_CLANG_ARGS=--target=x86_64-pc-windows-msvc -fms-compatibility -fms-extensions -fms-compatibility-version=19.50 !A:\=/!"
set "CARGO_INCREMENTAL=0"
rem the Android build's settings must not reach the desktop one (build-android-libs.sh calls this script)
set "CMAKE_GENERATOR="
set "CMAKE_ANDROID_NDK="
set "CMAKE_ANDROID_ARCH_ABI="
set "CMAKE_SYSTEM_VERSION="
set "CPATH="
set "GGML_CPU_ARM_ARCH="
rem cmake-rs leaves /O2 out of the Release flags (whisper ran 10x slower than real time); whisper-rs-sys passes any
rem CMAKE_* / GGML_* variable to cmake. A fixed x64 baseline (AVX2 + FMA, every PC since ~2013), not this PC's CPU.
set "CMAKE_C_FLAGS_RELEASE=/O2 /Ob2 /DNDEBUG"
set "CMAKE_CXX_FLAGS_RELEASE=/O2 /Ob2 /DNDEBUG"
set "GGML_NATIVE=OFF"
set "GGML_AVX=ON"
set "GGML_AVX2=ON"
set "GGML_FMA=ON"
set "GGML_F16C=ON"
where cmake >nul 2>nul || set "PATH=%PATH%;C:\Program Files\Microsoft Visual Studio\2022\Community\Common7\IDE\CommonExtensions\Microsoft\CMake\CMake\bin"
%*
