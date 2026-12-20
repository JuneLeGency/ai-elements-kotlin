#!/usr/bin/env bash
# CI only, one fresh emulator. Keep diagnostic output to test names, never device payloads.
set -euo pipefail
cd "$(dirname "$0")/.."
adb logcat -v raw -s TestRunner:I > >(awk '/^(started|finished|failed): [[:alnum:]_$]+\([[:alnum:]_.$]+\)$/ { print; fflush() }' | tee device-tests.log) &
observer=$!
trap 'kill "$observer" 2>/dev/null || true' EXIT

# Start the longest suite on a fresh emulator. Gradle runs each selected task once.
flags=(--no-parallel --max-workers=1 -Pandroid.testInstrumentationRunnerArguments.timeout_msec=180000)
timeout --kill-after=60s 42m ./gradlew :demo:connectedDebugAndroidTest connectedDebugAndroidTest "${flags[@]}" \
    -Pandroid.testInstrumentationRunnerArguments.alpineImageBase=http://10.0.2.2:8789
timeout --kill-after=30s 8m ./gradlew -p samples/published-consumer \
    :background-work:connectedDebugAndroidTest :inspection:connectedDebugAndroidTest "${flags[@]}"
python3 tools/check-android-test-results.py
