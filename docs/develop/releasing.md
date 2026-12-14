# Releasing

Releases are cut from `main` by pushing a tag. The `Release` workflow
(`.github/workflows/release.yml`) then:

1. validates a stable `vX.Y.Z` tag, an exact final CHANGELOG heading, matching `VERSION_NAME`,
   matching README/installation BOM coordinates without an unreleased notice,
   and that the commit belongs to `main`;
2. runs the reusable CI workflow on that commit: API checks, unit tests, lint, release/R8,
   isolated Maven consumers, the complete documentation site, and emulator E2E with the reference server;
3. publishes every artifact, the BOM included, to Maven Central, signed
   (`publishAndReleaseToMavenCentral`, [vanniktech/gradle-maven-publish-plugin](https://github.com/vanniktech/gradle-maven-publish-plugin));
4. creates the GitHub release with that CHANGELOG section as notes and the demo APK attached.

## Once per repository

- Verify the `io.github.junelegency` namespace on the [Central Portal](https://central.sonatype.com)
  and create a user token.
- Create a GPG key for signing and publish its public key to a key server.
- Add the repository secrets `MAVEN_CENTRAL_USERNAME`, `MAVEN_CENTRAL_PASSWORD` (the token),
  `SIGNING_KEY` (the ASCII-armoured private key) and `SIGNING_KEY_PASSWORD`.
- For the documentation site: enable GitHub Pages with "GitHub Actions" as the source and set the
  repository variable `PAGES_ENABLED=true`; CI then deploys `site/` on every push to `main`.

## Each release

Run the main branch CI checks on the exact commit before creating a public tag. Record focused runs separately from full coverage, including skips, retries and their reasons. For changes to processes, grants and background tasks, check all three areas.

1. Run the Shell tests on Linux and the development host. Exercise waiting parents, timeouts, stops, interrupted reads, held pipes and disposable workspaces. Repeat concurrency and process tests in fresh processes or containers.
2. Build APKs before starting a clean emulator. Start the reference service with its scripted model. Stage the pinned Alpine image on the runner and keep the original SHA-256 check on Android. Run the full Android suite including the standalone scheduler and inspection apps. Check reports with `tools/check-android-test-results.py` and cover active, disabled and revoked grants.
3. Build R8 and the independent Maven consumers with the final version. Check both BOMs, resolved dependencies and signing. Wait for both CI checks on that commit before pushing the tag. After publication verify Central consumption, the GitHub attachment and the deployed site.

```bash
# Set VERSION_NAME, the final changelog heading and the installation coordinates.
python3 tools/validate_release.py vX.Y.Z
git commit -am "Release X.Y.Z"
git push origin main
# Wait for CI on this exact commit. Only tag after both checks pass.
git tag vX.Y.Z
git push origin vX.Y.Z
# After publication, verify Central and start the next development snapshot.
tools/check-published-consumer.sh X.Y.Z central
```

Stable public APIs are preserved from the first public release, including 0.x. Read the
[compatibility policy](api-compatibility.md) before changing declarations or accepting an API diff.

Before tagging, run `tools/check-published-consumer.sh`, `tools/build-docs.sh`, `./gradlew apiCheck`,
and the affected device/live tests. Update the installation BOM version and snapshot notice,
README, CHANGELOG and roadmap together. Confirm the hosted site (including API symbol pages) is
accessible. Central namespace verification, signing credentials and Pages setup are maintainer
prerequisites; local publication does not verify them.

No remote publication takes place until all required jobs succeed. The demo APK is built before
publishing to Central, so a packaging failure cannot leave a half-finished release.
CI signs the Demo with its debug key. If signatures differ, back up app data before considering a reinstall. To upgrade an existing local installation in place, build the release tag with its original signing key.
