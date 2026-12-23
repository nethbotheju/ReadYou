# Release pipeline

Two apps are built from this fork:

| Track | App name | Application ID | Branch | Trigger | GitHub release assets |
|---|---|---|---|---|---|
| Stable | Read You | `io.github.nethbotheju.readyou` | `main` | tag `v*` | normal release, `ReadYou-<version>.apk` (standard) + `ReadYou-Kokoro-<version>.apk` (Kokoro build) |
| Nightly | Read You Nightly | `io.github.nethbotheju.readyou.nightly` | `nightly` | push to `nightly` | rolling pre-release `nightly`, `ReadYou-Nightly.apk` + `ReadYou-Kokoro-Nightly.apk` |

Both share the same codebase and signing config, but have separate application IDs,
data, launcher icons and update tracks, so they can be installed side by side.

## Nightly builds

1. Merge/cherry-pick the feature you want to test into `nightly` and push:

   ```sh
   git checkout nightly
   git merge feat/site-fetch-rules
   git push origin nightly
   ```

2. `Release Nightly` runs `assembleNightlyStandardRelease` and
   `assembleNightlyKokoroRelease` with `-PnightlyBuildNumber=<run>` and replaces
   the rolling `nightly` pre-release with `ReadYou-Nightly.apk` and
   `ReadYou-Kokoro-Nightly.apk`. `versionName` is `<base>-nightly.<run>`,
   `versionCode = 100000 + run`.
3. The installed **Read You Nightly** app checks
   `https://api.github.com/repos/nethbotheju/ReadYou/releases/tags/nightly`
   and offers the update when the release is newer than the installed build.
   `main` is not touched.

## Stable releases

1. Merge the tested `nightly` (or feature branch) into `main`.
2. Bump `versionName` and `versionCode` in `app/build.gradle.kts` (e.g. `0.16.3` / `48`).
3. Commit, tag and push:

   ```sh
   git checkout main
   git merge nightly
   git tag v0.16.3
   git push origin main v0.16.3
   ```

4. `Release Stable` verifies the tag matches `versionName`, builds
   `assembleGithubStandardRelease` and `assembleGithubKokoroRelease`, and creates release `v0.16.3` with
   `ReadYou-0.16.3.apk` and `ReadYou-Kokoro-0.16.3.apk`. Because it is a normal release, GitHub's
   `/releases/latest` returns it and the stable app offers the update.

## In-app updater

- Stable checks `https://api.github.com/repos/nethbotheju/ReadYou/releases/latest`
  and compares `tag_name` (major.minor.point) with the installed version.
- Nightly checks `.../releases/tags/nightly` and compares the release's
  `published_at` with the package install time.
- Asset selection is flavor-aware: the Kokoro build downloads the asset containing
  `Kokoro`; the standard build downloads the non-Kokoro asset.
- The update dialog downloads `latest.apk` into the cache directory and opens
  Android's package installer (`REQUEST_INSTALL_PACKAGES` permission declared;
  the system still asks for one confirmation tap).

## Kokoro build and model

- Gradle flavor dimension `engine`: `standard` (default, small, system TTS only) and
  `kokoro` (adds the `sherpa-onnx` arm64 runtime, `HAS_KOKORO=true`).
- The Kokoro model (~337 MB) is never bundled. The Kokoro build downloads it on demand
  in **Settings → Text to speech**, verifies its SHA-256, extracts it into app files and
  lets the user delete it. Kokoro-82M is Apache-2.0 (see
  `docs/third-party/Kokoro-82M-LICENSE.txt`); sherpa-onnx is Apache-2.0; the archive
  includes eSpeak NG data (GPLv3).

## Local builds

```sh
# Stable builds
./gradlew assembleGithubStandardRelease
./gradlew assembleGithubKokoroRelease

# Nightly builds (optional build number)
./gradlew assembleNightlyStandardRelease -PnightlyBuildNumber=1
./gradlew assembleNightlyKokoroRelease -PnightlyBuildNumber=1
```

## Notes

- Source is available in this public fork; both apps are GPLv3 derivatives of
  ReadYou with attribution. The Nightly app uses a dark inverted launcher icon
  and the label "Read You Nightly".
- The stable and nightly tracks are independent; a nightly never requires a
  merge to `main`.
