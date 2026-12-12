#!/usr/bin/env bash
# Capture 16 native comparisons (four presets × two themes × two locales) at 1000 × 1760 px.
set -euo pipefail
cd "$(dirname "$0")/.."
serial="${1:-}"
if [[ ! "$serial" =~ ^emulator-[0-9]+$ || $# -gt 2 || ( $# -eq 2 && "${2:-}" != "--skip-build" ) ]]; then
  echo 'Usage: tools/capture-element-styles.sh emulator-PORT [--skip-build] (disposable emulator only)' >&2
  exit 2
fi
command -v adb >/dev/null
command -v cwebp >/dev/null
if ! adb -s "$serial" shell getprop ro.kernel.qemu | grep -Eq '^1[[:space:]]*$'; then
  echo 'Capture requires a running Android emulator.' >&2
  exit 2
fi

if [[ "${2:-}" != "--skip-build" ]]; then
  ./gradlew :demo:assembleDebug :demo:assembleDebugAndroidTest --max-workers=2
fi
adb -s "$serial" install -r -t demo/build/outputs/apk/debug/demo-debug.apk
adb -s "$serial" install -r -t demo/build/outputs/apk/androidTest/debug/demo-debug-androidTest.apk

stage=build/element-styles
mkdir -p "$stage"
adb -s "$serial" shell am instrument -w \
  -e class 'dev.ai.elements.demo.ElementStyleScreenshotsTest#compareStyles' -e elementStyles true \
  dev.ai.elements.demo.test/androidx.test.runner.AndroidJUnitRunner | tee "$stage/capture.log"
if ! grep -Eq '^OK \(1 test\)[[:space:]]*$' "$stage/capture.log" ||
    grep -Eiq 'FAILURES!!!|INSTRUMENTATION_(ABORTED|FAILED)|Instrumentation run failed|Process crashed' "$stage/capture.log"; then
  echo "Capture failed. See $stage/capture.log" >&2
  exit 1
fi

# Finish every conversion before replacing any documentation asset.
images=()
for language in en zh-CN; do
  for theme in light dark; do
    for style in plain bloom ink mist; do
      name="$style-$theme-$language"
      adb -s "$serial" exec-out run-as dev.ai.elements.demo cat "files/element-styles/$name.png" > "$stage/$name.png"
      cwebp -quiet -q 89 "$stage/$name.png" -o "$stage/$name.webp"
      for earlier in "${images[@]:-}"; do
        if [[ -n "$earlier" ]] && cmp -s "$earlier" "$stage/$name.webp"; then
          echo "Duplicate rendered styles: $name and $earlier" >&2
          exit 1
        fi
      done
      images+=("$stage/$name.webp")
    done
  done
done
destination=docs/assets/screenshots/styles
mkdir -p "$destination"
cp "${images[@]}" "$destination/"
echo "Captured ${#images[@]} native style comparisons in $destination."
