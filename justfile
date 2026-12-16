set shell := ["bash", "-euo", "pipefail", "-c"]

avd := "pixel7_api37"

# Build debug APK
build:
    ./gradlew assembleDebug

# Build signed release APKs (universal, arm64-v8a, armeabi-v7a) and SHA256SUMS.txt
release:
    #!/usr/bin/env bash
    set -euo pipefail
    ./gradlew assembleRelease
    version=$(sed -nE 's/^[[:space:]]*versionName = "([^"]+)".*/\1/p' app/build.gradle.kts | head -n 1)
    out_dir="build/release/v${version}"
    rm -rf "$out_dir"
    mkdir -p "$out_dir"
    cp "app/build/outputs/apk/release/app-universal-release.apk" "$out_dir/steam-depot-v${version}-universal.apk"
    cp "app/build/outputs/apk/release/app-arm64-v8a-release.apk" "$out_dir/steam-depot-v${version}-arm64-v8a.apk"
    cp "app/build/outputs/apk/release/app-armeabi-v7a-release.apk" "$out_dir/steam-depot-v${version}-armeabi-v7a.apk"
    apksigner_bin=$(ls -1 "${ANDROID_HOME:-$ANDROID_SDK_ROOT}"/build-tools/*/apksigner | sort -V | tail -n 1)
    for apk in "$out_dir"/*.apk; do
        "$apksigner_bin" verify --print-certs "$apk"
    done
    (cd "$out_dir" && sha256sum "steam-depot-v${version}"-*.apk > SHA256SUMS.txt)
    ls -lh "$out_dir"

# Run JVM unit tests
test:
    ./gradlew testDebugUnitTest

# Check Kotlin formatting with ktlint
lint:
    ktlint "app/src/**/*.kt"

# Auto-format Kotlin sources with ktlint
format:
    ktlint --format "app/src/**/*.kt"

# Start the Android 17 emulator
emulator name=avd:
    emulator -avd "{{ name }}" &

# Wait until connected emulator/device finishes booting
emu-wait:
    adb wait-for-device
    adb shell 'while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 1; done'

# Install debug APK onto the connected emulator/device
install: build
    adb install -r app/build/outputs/apk/debug/app-debug.apk

# Install and launch MainActivity
run: install
    adb shell am start -n com.steamdepot.android/.MainActivity

# Tail app logs from adb logcat
logs:
    adb logcat -v time | grep -E "SteamDepot-|AndroidRuntime"

# Capture screenshot from connected emulator/device
screenshot out="screenshot.png":
    adb exec-out screencap -p > "{{ out }}"

# Seed a synthetic multi-thousand-file game on the connected device for fast deletion testing
seed-delete-test count="5000" dir_name="Project_Zomboid" depot_id="108604":
    bash scripts/seed_delete_fixture.sh "{{ count }}" "{{ dir_name }}" "{{ depot_id }}"
