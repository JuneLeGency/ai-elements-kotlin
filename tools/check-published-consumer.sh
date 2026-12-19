#!/usr/bin/env bash
# Publish to an isolated file repository, then compile apps with Maven coordinates only.
set -euo pipefail
cd "$(dirname "$0")/.."
version="${1:-$(sed -n 's/^VERSION_NAME=//p' gradle.properties)}"
case "${2:-local}" in
  local)
    repository="$PWD/build/consumer-repository"
    ./gradlew publishToMavenLocal "-PVERSION_NAME=$version" "-Dmaven.repo.local=$repository"
    python3 tools/check-artifact-layers.py "$repository" "$version"
    ;;
  central)
    repository="https://repo.maven.apache.org/maven2"
    ;;
  *)
    echo "Usage: $0 [version] [local|central]" >&2
    exit 2
    ;;
esac
python3 tools/build-component-docs.py --check --export-samples samples/published-consumer/build/component-samples
./gradlew -p samples/published-consumer --max-workers=2 checkLayers assembleDebug assembleRelease lintDebug \
  :documents:testDebugUnitTest :sites:testDebugUnitTest :inspection:testDebugUnitTest :inspection:assembleDebugAndroidTest \
  :in-app-agent:testDebugUnitTest :personal-agent:testDebugUnitTest :memory:testDebugUnitTest :knowledge:testDebugUnitTest :identity:testDebugUnitTest :web-search:testDebugUnitTest :background-work:assembleDebugAndroidTest \
  "-PlibraryVersion=$version" "-PartifactRepository=$repository"
