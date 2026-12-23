<div align="center">
    <img width="200" height="200" style="display: block; border: 1px solid #f5f5f5; border-radius: 9999px;" src="https://raw.githubusercontent.com/ReadYouApp/ReadYou/main/fastlane/metadata/android/en-US/images/icon.png">
</div>

<br>
<br>
<br>

<div align="center">
    <img alt="GitHub" src="https://img.shields.io/github/license/nethbotheju/ReadYou?color=c3e7ff&style=flat-square">
    <a target="_blank" href="https://github.com/nethbotheju/ReadYou/releases">
        <img alt="Version" src="https://img.shields.io/github/v/release/nethbotheju/ReadYou?color=c3e7ff&label=version&style=flat-square">
    </a>
    <img alt="GitHub last commit" src="https://img.shields.io/github/last-commit/nethbotheju/ReadYou?color=c3e7ff&style=flat-square">
</div>

<div align="center">
    <h1>Read You</h1>
    <p>An Android RSS reader presented in <a target="_blank" href="https://m3.material.io/">Material You</a> style.</p>
    <p><strong>Personal fork by <a target="_blank" href="https://github.com/nethbotheju">nethbotheju</a>, based on <a target="_blank" href="https://github.com/ReadYouApp/ReadYou">Read You</a> by Ashinch and contributors (GPLv3). Not affiliated with or endorsed by the upstream project.</strong></p>
    <p>English&nbsp;&nbsp;|&nbsp;&nbsp;
    <a target="_blank" href="https://github.com/ReadYouApp/ReadYou/blob/main/README-de.md">Deutsch</a>&nbsp;&nbsp;|&nbsp;&nbsp;
    <a target="_blank" href="https://github.com/ReadYouApp/ReadYou/blob/main/README-zh-CN.md">简体中文</a>&nbsp;&nbsp;|&nbsp;&nbsp;
    <a target="_blank" href="https://github.com/ReadYouApp/ReadYou/blob/main/README-zh-TW.md">繁體中文 (Outdated)</a>&nbsp;&nbsp;|&nbsp;&nbsp;
    <a target="_blank" href="https://github.com/ReadYouApp/ReadYou/blob/main/README-fa.md">فارسی (Outdated)</a></p>
    <br/>
    <br/>
    <img src="https://raw.githubusercontent.com/ReadYouApp/ReadYou/main/fastlane/metadata/android/en-US/images/phoneScreenshots/startup.png" width="19.2%" alt="startup" />
    <img src="https://raw.githubusercontent.com/ReadYouApp/ReadYou/main/fastlane/metadata/android/en-US/images/phoneScreenshots/feeds.png" width="19.2%" alt="feeds" />
    <img src="https://raw.githubusercontent.com/ReadYouApp/ReadYou/main/fastlane/metadata/android/en-US/images/phoneScreenshots/flow.png" width="19.2%" alt="flow" />
    <img src="https://raw.githubusercontent.com/ReadYouApp/ReadYou/main/fastlane/metadata/android/en-US/images/phoneScreenshots/read.png" width="19.2%" alt="read" />
    <img src="https://raw.githubusercontent.com/ReadYouApp/ReadYou/main/fastlane/metadata/android/en-US/images/phoneScreenshots/settings.png" width="19.2%" alt="settings" />
    <br/>
    <br/>
</div>

## Features

**Read You** is an Android RSS reader presented in [Material You](https://m3.material.io/) style.

The following are the progress made so far and the goals to be worked on in the near future:

- [x] Subscribe to RSS links
- [x] Import or export OPML files
- [x] Notification of new articles
- [x] Article readability optimization
- [x] Full content parse for original articles
- [x] Multi-account
- [x] Read aloud
- [ ] Android widget
- [ ] ...

### Fork additions

This fork builds on upstream Read You with:

- Site fetch rules for full-content requests that need specific headers or handling
- Hidden WebView fallback to render full articles when plain HTTP retrieval fails, with ad and boilerplate cleanup
- Daily AI digest powered by Gemini or OpenCode Go, using your own API key stored encrypted on-device
- Digest summaries grouped by your feed groups, with article links that jump back into the reader
- Text-to-speech settings with engine and voice selection, speed/pitch controls, preview, and long-article playback controls
- Optional **Read You Kokoro** build with on-device neural voices (Kokoro-82M via sherpa-onnx, arm64) and an on-demand model download; the standard build stays small and uses system TTS
- Error and retry state when full-content fetching fails on the reading page
- Two release channels — stable **Read You** and **Read You Nightly** — with in-app update checks and APK installation

## Text to speech

**Read aloud** has two paths:

- **Standard build:** uses Android's system text-to-speech framework. Install an open-source TTS engine app, download a voice inside that app, then select it in **Settings → Text to speech**. No speech engine or models are bundled in this build.
- **Read You Kokoro build:** bundles the open-source [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) runtime (arm64) and lets you download the **Kokoro-82M / Kokoro 53 Speakers** model (~337 MB, Apache-2.0) inside **Settings → Text to speech**. After downloading, select `Heart`, `Bella`, `Emma`, `George`, etc. for fully offline neural playback with prefetch buffering. The model is not included in the APK and can be deleted/re-downloaded from the settings page. You can still switch back to system TTS there. See `docs/third-party/Kokoro-82M-LICENSE.txt` for the model license; the download also contains eSpeak NG data (GPLv3).

Recommended open-source engines for the standard build:

- [SherpaTTS](https://f-droid.org/en/packages/org.woheller69.ttsengine) — Piper and Coqui neural voices with a built-in model downloader (F-Droid / GitHub)
- [VoxSherpa TTS](https://github.com/CodeBySonu95/VoxSherpa-TTS) — Kokoro-82M and Piper voices with system-wide TTS mode (Android 11+, ARM64)
- [Marmalade TTS](https://f-droid.org/packages/app.marmalade.tts) — offline neural voices
- [RHVoice](https://f-droid.org/packages/com.github.olga_yakovleva.rhvoice.android) — compact multilingual voices
- [eSpeak NG](https://f-droid.org/packages/com.reecedunn.espeak) — lightweight synthesis with 100+ languages
- [More engines on F-Droid](https://f-droid.org/categories/text-to-speech)

Choose the engine, voice, speed and pitch in **Settings → Text to speech**. Read You selects the installed engine and voice per app, so you do not need to change your system default TTS.

## Integration

**Read You** integrates with some of third-party service APIs to support you in using your existing cloud accounts as data sources.

- [x] Fever
- [x] Google Reader
- [x] FreshRSS
- [ ] Miniflux
- [ ] Tiny Tiny RSS
- [ ] Inoreader
- [ ] Feedly
- [ ] Feedbin
- [ ] ...

## Download

Releases for this fork are published on the [Releases page](https://github.com/nethbotheju/ReadYou/releases). There are two separate apps, and each is published in two builds:

- **Read You** (`io.github.nethbotheju.readyou`) — stable releases, updated from tagged `v*` releases.
  - `ReadYou-<version>.apk` — standard build, system TTS only, all ABIs (~11 MB)
  - `ReadYou-Kokoro-<version>.apk` — includes the on-device Kokoro engine (arm64 only, ~36 MB); model downloaded separately (~337 MB)
- **Read You Nightly** (`io.github.nethbotheju.readyou.nightly`) — rolling preview builds from the `nightly` branch, with a dark launcher icon and separate app data.
  - `ReadYou-Nightly.apk` / `ReadYou-Kokoro-Nightly.apk`

The standard and Kokoro builds share the same application ID, signing key and app data, so you can switch by installing the other build without losing feeds or settings. The in-app updater automatically picks the matching asset for the installed build.

Both channels can check for and install updates in-app from **Settings → Tips & support**, and they can be installed side by side. Since this fork uses its own application ID, it installs separately from the upstream app; back up or export your feeds and settings before switching.

See [docs/release-pipeline.md](docs/release-pipeline.md) for the release flow, tagging, and local build commands.

Upstream builds are distributed through [ReadYouApp/ReadYou](https://github.com/ReadYouApp/ReadYou/releases), [F-Droid](https://f-droid.org/packages/me.ash.reader/), and Google Play, and are maintained by the upstream project.

## Nightly

Nightly builds are published automatically when the `nightly` branch is updated. Each run replaces the rolling pre-release tagged `nightly` with the latest `ReadYou-Nightly.apk`.

You can download it from the [Nightly release](https://github.com/nethbotheju/ReadYou/releases/tag/nightly) or let **Read You Nightly** update itself in-app. Workflow runs are visible on the [Actions page](https://github.com/nethbotheju/ReadYou/actions).

**Remember to back up your data before trying Nightly builds in case of any issues.**

## Sponsorship

**Read You** is free open source software maintained upstream by Ashinch. If you appreciate the original work, consider supporting the upstream author:

[<img src="https://s1.ax1x.com/2023/01/12/pSnHqpQ.png" alt="donate" height="80">](https://ash7.io/sponsor)

Thanks for all the love and support.❤️

## Localization

Thank you to all the **Read You** translators. Translations are maintained by the upstream project; to contribute a translation, visit [Weblate](https://hosted.weblate.org/engage/readyou/).

[<img src="https://hosted.weblate.org/widgets/readyou/-/horizontal-auto.svg" alt="" />](https://hosted.weblate.org/engage/readyou/)

## Build

> Welcome to open a [pull request](https://github.com/nethbotheju/ReadYou/pulls). [GitHub Actions](https://github.com/nethbotheju/ReadYou/actions) builds APK artifacts for each commit and publishes nightly and stable releases.

**Read You** is based on [Jetpack Compose](https://developer.android.com/jetpack/compose) toolkit for building Android's native UI.

1. First get the source code of this fork:

   ```shell
   git clone https://github.com/nethbotheju/ReadYou.git
   ```

2. Then open it via [Android Studio (latest version)](https://developer.android.com/studio).

3. When you click the `▶ Run` button, it will be built and run automatically.

    > In case of lag, please select Release version build.

Local release builds:

```shell
./gradlew :app:assembleGithubStandardRelease
./gradlew :app:assembleGithubKokoroRelease
./gradlew :app:assembleNightlyStandardRelease -PnightlyBuildNumber=1
./gradlew :app:assembleNightlyKokoroRelease -PnightlyBuildNumber=1
```

## Credits

### Upstream

- [Read You](https://github.com/ReadYouApp/ReadYou) by Ashinch and contributors — the project this fork is based on (GPLv3).

### Open Source Projects

- [MusicYou](https://github.com/Kyant0/MusicYou)
- [ParseRSS](https://github.com/muhrifqii/ParseRSS)
- [Readability4J](https://github.com/dankito/Readability4J)
- [opml-parser](https://github.com/mdewilde/opml-parser)
- [compose-html](https://github.com/ireward/compose-html)
- [Rome](https://github.com/rometools/rome)
- [Feeder](https://gitlab.com/spacecowboy/Feeder)
- [Seal](https://github.com/JunkFood02/Seal)
- [news-flash](https://gitlab.com/news-flash)
- [besticon](https://github.com/mat/besticon)
- [Jiffy Reader](https://github.com/ansh/jiffyreader.com)
- ...

### Special Thanks

[<img src="https://avatars.githubusercontent.com/u/76829190?v=4" width="180" height="180" style="display: block; border: 1px solid #f5f5f5; border-radius: 9999px;"/>](https://github.com/Kyant0)

Thanks to **@Kyant0** for the design inspiration and Monet engine implementation for **Read You**.

[<img src="https://resources.jetbrains.com/storage/products/company/brand/logos/jb_beam.png" width="200" alt="Copyright © 2000-2023 JetBrains s.r.o. JetBrains and the JetBrains logo are registered trademarks of JetBrains s.r.o."/>](https://www.jetbrains.com/)

Thanks to **JetBrains** for allocating free open-source licences for IDEs for **Read You**.

[<img src="https://hosted.weblate.org/widgets/readyou/-/287x66-white.png"  width="200"/>](https://hosted.weblate.org/engage/readyou/)

Thanks to **Weblate** for providing free hosting of open source projects for **Read You**.

## License

GNU GPL v3.0 © [Read You](https://github.com/ReadYouApp/ReadYou) contributors and fork contributors. See [LICENSE](LICENSE).
