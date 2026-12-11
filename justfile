set shell := ["bash", "-euo", "pipefail", "-c"]

avd := "pixel7_api37"

# Build debug APK
build:
    ./gradlew assembleDebug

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
