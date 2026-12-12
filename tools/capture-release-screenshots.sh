#!/usr/bin/env bash
# Use a disposable emulator. Installs the debug Demo and its instrumentation package.
set -euo pipefail
cd "$(dirname "$0")/.."
serial="${1:-${ANDROID_SERIAL:-}}"
if [[ ! "$serial" =~ ^emulator-[0-9]+$ ]]; then
  echo 'Usage: tools/capture-release-screenshots.sh emulator-PORT (disposable emulator only)' >&2
  exit 2
fi
command -v adb >/dev/null
command -v cwebp >/dev/null
./gradlew :demo:assembleDebug :demo:assembleDebugAndroidTest --max-workers=2
mkdir -p build/release-screens build/task-screens
adb -s "$serial" install -r -t demo/build/outputs/apk/debug/demo-debug.apk
adb -s "$serial" install -r -t demo/build/outputs/apk/androidTest/debug/demo-debug-androidTest.apk
# Connected tests can uninstall the app. Collect both suites before replacing site assets.
capture_suite() {
  local test_class="$1" option="$2" log="$3"
  adb -s "$serial" shell am instrument -w \
    -e class "dev.ai.elements.demo.$test_class" -e "$option" true \
    dev.ai.elements.demo.test/androidx.test.runner.AndroidJUnitRunner | tee "$log"
  # am instrument can exit successfully after a crash. Require an actual JUnit result.
  if ! grep -Eq '^OK \(1 test\)[[:space:]]*$' "$log" ||
      grep -Eiq 'FAILURES!!!|INSTRUMENTATION_(ABORTED|FAILED)|Instrumentation run failed|Process crashed' "$log"; then
    echo "Capture failed for $test_class. See $log" >&2
    exit 1
  fi
}
capture_suite ReleaseScreenshotsTest releaseScreenshots build/release-screenshots.log
capture_suite 'PersonalAgentScreenshotsTest#taskCenter' personalScreenshots build/task-screenshots.log

for language in en zh-CN; do
  for theme in light dark; do
    landing="landing-$theme-$language"
    tasks="tasks-$theme-$language"
    adb -s "$serial" pull "/sdcard/Android/data/dev.ai.elements.demo/files/release-screens/$landing.png" "build/release-screens/$landing.png"
    adb -s "$serial" exec-out run-as dev.ai.elements.demo cat "files/task-screens/$tasks.png" > "build/task-screens/$tasks.png"
    cwebp -quiet -q 88 "build/release-screens/$landing.png" -o "build/release-screens/$landing.webp"
    cwebp -quiet -q 89 "build/task-screens/$tasks.png" -o "build/task-screens/$tasks.webp"
  done
done
for language in en zh-CN; do
  for theme in light dark; do
    cp "build/release-screens/landing-$theme-$language.webp" "build/task-screens/tasks-$theme-$language.webp" docs/assets/screenshots/
  done
done
printf 'Captured eight screenshots. Inspect both languages and themes before committing.\n'
