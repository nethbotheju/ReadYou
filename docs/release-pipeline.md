# Release pipeline

Two apps are built from this fork:

| Track | App name | Application ID | Branch | Trigger | GitHub release |
|---|---|---|---|---|---|
| Stable | Read You | `io.github.nethbotheju.readyou` | `main` | tag `v*` | normal release, asset `ReadYou-<version>.apk` |
| Nightly | Read You Nightly | `io.github.nethbotheju.readyou.nightly` | `nightly` | push to `nightly` | rolling pre-release `nightly`, asset `ReadYou-Nightly.apk` |

Both share the same codebase and signing config, but have separate application IDs,
data, launcher icons and update tracks, so they can be installed side by side.

## Nightly builds

1. Merge/cherry-pick the feature you want to test into `nightly` and push:

   ```sh
   git checkout nightly
   git merge feat/site-fetch-rules
   git push origin nightly
   ```

2. `Release Nightly` runs `assembleNightlyRelease -PnightlyBuildNumber=<run>` and
   replaces the rolling `nightly` pre-release with `ReadYou-Nightly.apk`.
   `versionName` is `<base>-nightly.<run>`, `versionCode = 100000 + run`.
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
   `assembleGithubRelease`, and creates release `v0.16.3` with
   `ReadYou-0.16.3.apk`. Because it is a normal release, GitHub's
   `/releases/latest` returns it and the stable app offers the update.

## In-app updater

- Stable checks `https://api.github.com/repos/nethbotheju/ReadYou/releases/latest`
  and compares `tag_name` (major.minor.point) with the installed version.
- Nightly checks `.../releases/tags/nightly` and compares the release's
  `published_at` with the package install time.
- The update dialog downloads `latest.apk` into the cache directory and opens
  Android's package installer (`REQUEST_INSTALL_PACKAGES` permission declared;
  the system still asks for one confirmation tap).

## Local builds

```sh
# Stable GitHub build
./gradlew assembleGithubRelease

# Nightly build (optional build number)
./gradlew assembleNightlyRelease -PnightlyBuildNumber=1
```

## Notes

- Source is available in this public fork; both apps are GPLv3 derivatives of
  ReadYou with attribution. The Nightly app uses a dark inverted launcher icon
  and the label "Read You Nightly".
- The stable and nightly tracks are independent; a nightly never requires a
  merge to `main`.
