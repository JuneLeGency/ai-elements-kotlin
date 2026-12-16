# Published artifact consumers

This is a separate Gradle build, deliberately not included by the main settings file.
It shares the tested toolchain version catalog and the three minimal app source files, but has
**no project dependencies, composite substitution or Maven Local fallback**. All AI Elements
coordinates resolve exclusively from the repository passed with `-PartifactRepository`.

From the repository root:

```bash
tools/check-published-consumer.sh
# Or validate a candidate version without publishing remotely:
tools/check-published-consumer.sh 0.6.1-local-check
# From the corresponding v0.6.1 tag, resolve the stable release from Maven Central:
tools/check-published-consumer.sh 0.6.1 central
```

Local mode publishes to `build/consumer-repository`. Central mode reads the specified release from Maven Central. Both modes compile and shrink the consumer apps.

| App | Purpose |
|---|---|
| `ui-only` | Only UI + transitive chat, offline backend, minSdk 24 |
| `pure-client` | Minimal AG-UI app, minSdk 24 |
| `in-app-agent` | Minimal harness with filesystem and planning, minSdk 26 |
| `web-fetch` | HTTPS reading with jsoup. No UI, scheduler or task runtime. |
| `knowledge` | App-selected documents without jsoup, network permissions, UI or task runtime. |
| `web-search` | Search with an app model or direct provider, no Compose, runtime or scheduler, minSdk 26 |
| [`inspection`](inspection/README.md) | Standalone inspection workflow with three synthetic photos, selective review, grouped questions and recovery. Run `tools/check-inspection.sh central` for 0.6.1, or `tools/check-inspection.sh central 0.6.0` for the basic flow. |
| [`documents`](documents/src/main/kotlin/DocumentAssistant.kt) | Two projects, one model. Revoke access during a read and inspect loopback requests, events and observations. No task runtime or UI. |
| [`sites`](sites/src/main/kotlin/SiteHost.kt) | Bind a scheduled inspection to the original site, share admission capacity, reopen the task store and reject orphaned assignments. No Shell or UI. |
| `identity` | Use a versioned assistant identity or separately authorize a confirmed greeting on minSdk 24. No Compose, memory, scheduler or task runtime. |
| `memory` | Account-scoped notebooks and reviewed imports without Compose, task runtime or scheduler |
| `personal-agent` | Offline chat and independent task execution with the public runtime AAR, minSdk 26 |
| `background-work` | Plain WorkManager app using only the scheduler BOM and standalone AAR, minSdk 26 |
| `scheduler-only` | Scheduled agent via the scheduler BOM without Compose or runtime, minSdk 26 |
| `integrations` | Resolves every optional artifact together; desugaring, native packaging and R8 |

Use a JDK 21 and the Android SDK specified in Installation. Set `ANDROID_HOME` (or an untracked
`local.properties` in this directory). The reference server is needed only to run the pure-client
sample, not to compile it. The in-app agent needs the local Ollama model described in `samples/README.md`.

The scheduler and its integration with the personal agent ship separately. Use `harness-scheduler-runtime` only for the integration. The `checkLayers` task inspects resolved Maven artifacts for each minimal app. BOM constraints do not count as loaded artifacts. The integration consumer also exercises the optional scheduler bridge.

The [user profile example](identity/src/main/kotlin/UserPreferences.kt) needs a local 0.6.2-SNAPSHOT or newer build. Use `tools/check-published-consumer.sh 0.6.2-local-profile` to test it. The `personal-agent` run progress screen and consumer test also require this candidate. Use the matching release tag for 0.6.1. In `personal-agent`, `Grants.kt` shows task-scoped recall alongside discoverable tools. Both paths use explicit task permissions. In `in-app-agent`, the model uses a 25-message history window, retains tool turns and limits repeated reads. Use the matching tag to verify a published release.

For read-only task review, `ui-only` opens a local tool card from an app-owned `AgentTaskView`. The `personal-agent` example resolves a specific task and run through `priorRun` in `Grants.kt`.

The `in-app-agent` module compiles `Routing.kt` against the published harness. Its unit test verifies that a revoked grant blocks both credential access and HTTP dispatch.

The `personal-agent` unit test runs two conversations against a loopback model. It verifies exact cost attribution and blocks a second reservation against the same account using only published AARs.

The `personal-agent` recovery test uses only the published runtime and its dependencies. A loopback model requests a calculation, then drops the connection. The restarted task sends the original tool exchange without executing the calculator again, even with a one-call task limit.

The background-read test makes the first read wait for a second read requested by the model. It checks that only the provisional request sees the pending notice and the final request receives both real results.

## Public search and scheduling APIs

The `web-search` sample compiles an existing `::SearchItem` reference, applies a host domain restriction and branches on `SearchFailure.kind`. Its unit test rejects an empty key locally. After local verification, run it with the isolated Maven repository.

```bash
./gradlew -p samples/published-consumer :web-search:testDebugUnitTest \
  -PlibraryVersion=0.6.1-local-check -PartifactRepository="$PWD/build/consumer-repository"
```

The `background-work` instrumentation test uses WorkManager to check independent execution IDs, success, failure, retry and cancellation using only the scheduler BOM and standalone artifact.

## Cold start check

Build the library and sample from the project root. Select one test emulator and install the sample and its instrumentation APK. The probe clears the sample's diagnostic history. The first invocation enqueues three independent requests with a minimum 30-second delay. Wait until the scheduler has recorded all three starts before running the second invocation. Keep the app closed between phases.

```bash
tools/check-published-consumer.sh 0.4.4-local-scheduler
./gradlew -p samples/published-consumer :background-work:assembleDebugAndroidTest -PlibraryVersion=0.4.4-local-scheduler -PartifactRepository="$PWD/build/consumer-repository"
apk_dir=samples/published-consumer/background-work/build/outputs/apk
pkg=dev.ai.elements.samples.backgroundwork
adb install -r -t "$apk_dir/debug/background-work-debug.apk"
adb install -r -t "$apk_dir/androidTest/debug/background-work-debug-androidTest.apk"
adb shell am instrument -w -e class "$pkg.WorkSchedulerTest" "$pkg.test/androidx.test.runner.AndroidJUnitRunner"
adb shell am instrument -w -e class "$pkg.ColdStartProbe" -e probe enqueue "$pkg.test/androidx.test.runner.AndroidJUnitRunner"
# Repeat this read until the three probe records appear. Android may batch the jobs.
adb shell run-as "$pkg" cat no_backup/ai-elements-work-starts.json
adb shell am instrument -w -e class "$pkg.ColdStartProbe" -e probe verify "$pkg.test/androidx.test.runner.AndroidJUnitRunner"
```

For manual checks, open Scheduler sample, schedule a delayed or periodic run and return Home. Compare the PID and process start time in the history. The notification is optional. Cancel the sample work when finished.
