# AGENTS.md

Personal fork of [ReadYouApp/ReadYou](https://github.com/ReadYouApp/ReadYou) (GPLv3). Keep changes fork-specific, preserve GPLv3 and third-party notices, and keep the source public.

## Identities

| Track | App | Application ID | Branch | Flavor |
|---|---|---|---|---|
| Stable | Read You | `io.github.nethbotheju.readyou` | `main` | `githubStandard` / `githubKokoro` |
| Nightly | Read You Nightly | `io.github.nethbotheju.readyou.nightly` | `nightly` | `nightlyStandard` / `nightlyKokoro` |

- Kotlin package stays `me.ash.reader`; upstream app `me.ash.reader` installs separately.
- Gradle flavor dimension `engine`: `standard` (default, system TTS only, all ABIs) and `kokoro` (adds sherpa-onnx arm64 runtime + Kokoro UI; model is downloaded on demand, never bundled). `HAS_KOKORO` BuildConfig flag distinguishes them.
- Do not change IDs, flavors, icons, signing config, or updater API URLs without updating the other side (workflows, strings, updater, docs).

## Release flow

1. **Feature work:** branch from `main` or `nightly`; PRs target `main`.
2. **Nightly:** merge the feature into `nightly` and push.
   - `Release Nightly` runs automatically on push to `nightly` (and via `workflow_dispatch`).
   - Builds `assembleNightlyStandardRelease` and `assembleNightlyKokoroRelease` with `-PnightlyBuildNumber=<run_number>`.
   - Builds both `nightlyStandard` and `nightlyKokoro`, replacing the rolling pre-release tag `nightly` with assets `ReadYou-Nightly.apk` and `ReadYou-Kokoro-Nightly.apk`.
   - No manual version bump or tag for nightly. Do not create per-nightly tags.
   - `Build Commit` is skipped on `nightly`.
3. **Promote:** after testing the Nightly app, merge `nightly` into `main` (PR or local merge). This only runs `Build Commit`; no stable release is published.
4. **Stable:** on `main`, bump `versionName` and `versionCode` in `app/build.gradle.kts`, commit, then tag and push:

   ```sh
   git tag v0.16.3
   git push origin main v0.16.3
   ```

   - Tag must match `versionName` or `Release Stable` fails.
   - Publishes a normal release with `ReadYou-<version>.apk` and `ReadYou-Kokoro-<version>.apk`; `/releases/latest` picks it up.
   - In-app updater selects the asset matching `BuildConfig.HAS_KOKORO`.
   - Increase `versionCode` every stable release.
5. **Sync:** merge `main` back into `nightly` after a stable bump so nightly uses the new base `versionName`. Pushing triggers a new nightly build.

`nightly` should stay promotable: keep throwaway experiments off it or revert them before merging into `main`.

## Nightly versioning

- Nightly is one rolling release (`nightly` tag / `ReadYou-Nightly.apk`), not a list of tagged versions.
- Each APK still gets an automatic build version: `versionName = <base>-nightly.<run_number>`, `versionCode = 100000 + run_number`. Base comes from the branch's `versionName`.
- No manual bump is needed for nightly; build numbers always increase via the workflow run number.

## In-app updates

- Stable checks `https://api.github.com/repos/nethbotheju/ReadYou/releases/latest` and compares `tag_name` semver with the installed version.
- Nightly checks `https://api.github.com/repos/nethbotheju/ReadYou/releases/tags/nightly` and compares the release's `published_at` with the installed app's `lastUpdateTime`.
- Both download the release APK and open Android's package installer.
- Repository setting required: **Settings → Actions → General → Workflow permissions → Read and write** (release workflows need `contents: write`).

## Workflow files

- `.github/workflows/release_nightly.yml` — push to `nightly` → rolling prerelease `nightly`.
- `.github/workflows/release_stable.yml` — `v*` tag → normal stable release.
- `.github/workflows/build_commit.yaml` — every push except `nightly`; uploads build artifact.
- `.github/workflows/build_pull_request.yaml`, `testing.yml` — PR build/tests.
- Both release workflows and `testing.yml` retry the Gradle command once on transient dependency-resolution failure.

## Conventions

- Match existing Material 3 UI/components; do not redesign existing screens.
- In README/docs, describe full-content rule support as "site fetch rules"; do not advertise paywall bypass.
- Keep `docs/third-party/` license notices and GPLv3 attribution intact.
- Keep `docs/release-pipeline.md` and README release sections in sync with workflow changes.

## Checks

```sh
./gradlew :app:testGithubStandardDebugUnitTest :app:testGithubStandardReleaseUnitTest
./gradlew :app:assembleGithubStandardRelease :app:assembleGithubKokoroRelease
./gradlew :app:assembleNightlyStandardRelease :app:assembleNightlyKokoroRelease -PnightlyBuildNumber=1
```
