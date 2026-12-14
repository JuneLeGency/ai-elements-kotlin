#!/usr/bin/env bash
# Compile only the inspection host. Other consumers may require newer library symbols.
set -euo pipefail
cd "$(dirname "$0")/.."
case "${1:-central}" in
  central)
    version="${2:-0.6.1}"
    repository=https://repo.maven.apache.org/maven2
    candidate=true
    if [[ "$version" == "0.6.0" ]]; then candidate=false; fi
    ;;
  candidate)
    version="${2:-0.6.1-local-inspection}"
    repository="$PWD/build/consumer-repository"
    candidate=true
    if [[ ! -d "$repository/io/github/junelegency/harness/harness-runtime/$version" ]]; then
      ./gradlew publishToMavenLocal "-PVERSION_NAME=$version" "-Dmaven.repo.local=$repository"
    fi
    python3 tools/check-artifact-layers.py "$repository" "$version"
    ;;
  *)
    echo "Usage: $0 central [version] | candidate [local-version]" >&2
    exit 2
    ;;
esac
./gradlew -p samples/published-consumer --max-workers=2 --console=plain \
  :inspection:checkLayers :inspection:testDebugUnitTest :inspection:lintDebug \
  :inspection:assembleDebug :inspection:assembleRelease :inspection:assembleDebugAndroidTest \
  "-PlibraryVersion=$version" "-PartifactRepository=$repository" "-PinspectionCandidate=$candidate"
