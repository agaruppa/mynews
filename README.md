English | [Русский](README.ru.md)

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/icon.png" width="96" height="96" alt="My News icon" />
</p>

<h1 align="center">My News</h1>

<p align="center">
  An Android RSS reader built for magazine-style reading<br />
  <sub>Illustrated card list · magazine article page · Feedbin, FreshRSS, Miniflux &amp; local feeds · full Russian UI</sub>
</p>

<p align="center">
  <a href="https://github.com/agaruppa/mynews/releases/latest"><img src="https://img.shields.io/github/v/release/agaruppa/mynews?label=Release&color=111111" alt="Latest Release" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-blue.svg" alt="License: GPL-3.0" /></a>
  <img src="https://img.shields.io/badge/Android-11%2B-3DDC84" alt="Android 11+" />
</p>

> **Not in the official F-Droid store**
>
> These apps are free and non-commercial — I only wanted to share them. They are not in the official F-Droid catalog: it requires at least six months of public development, and I'm not playing that game. I will not submit them again. They are distributed only from my repository: install from there if you want them, or just move on.
>
> Add the repository: https://agaruppa.github.io/fdroid/

An Android RSS reader built for **magazine-style reading**: articles are shown as large illustrated cards with generous spacing and typography, and the reader page is laid out like a magazine page rather than a plain list of headlines.

My News is a fork of [Capy Reader](https://github.com/jocmp/capyreader), modified for a single purpose — to make daily reading feel like flipping through a magazine.

## Where it comes from

| | |
|---|---|
| Upstream project | [Capy Reader](https://github.com/jocmp/capyreader) by [jocmp](https://github.com/jocmp) |
| Based on | tag `2026.11.1217` |
| License | GNU GPL-3.0 — inherited, unchanged (see [LICENSE](LICENSE)) |

This is an unofficial fork. It is not affiliated with or endorsed by the upstream author.

## What was changed

The fork keeps the upstream engine (feed parsing, sync with Feedbin / FreshRSS / Miniflux / local feeds, widgets) and changes presentation and a few workflows:

- **Magazine reading mode made the default presentation.** Article lists use the illustrated card layout — a picture, a wide title and a short excerpt per story — and the article page keeps the spacious magazine typography, so the app opens and reads like a magazine.
- **Full rebranding.** New application name, icon, navigation mark, notification icon and widget graphics. All artwork of the original brand was replaced or removed.
- **Complete Russian interface**, including a Russian locale declaration so Android's per-app language setting switches the whole app.
- **New "Folders" screen** in Settings (under the account section): list all feeds folders with the number of feeds in each, create a folder together with the feeds that belong to it, rename, delete with confirmation, and toggle feeds in or out of a folder.
- **Optional article translation with a key in the Android Keystore.** Headlines and article bodies can be translated by an online engine, or by a chat model of your choice with your own API key. The key is encrypted with an AES-256-GCM key held by the Android Keystore and is never stored in plain preferences; translation is off until you turn it on.
- **Cache and storage maintenance.** A Maintenance screen shows the space used by the database, images, HTTP cache, other cache and translations, and lets you set a cache limit (MB) and an article retention (days), run a cleanup now and compact the database.
- **Per-channel daily quota** for translated articles, with a "Show all" option.
- **About screen cleaned up**: donation links, project websites and marketing lines removed; the GPL attribution line to the upstream project is kept.
- **Saved images** go to `Pictures/My News`.
- **Crash log export** writes `mynews_crash_logs.txt`; nothing is sent anywhere automatically — the file is created locally and you choose the recipient through Android's share sheet.

## Screenshots

<table>
  <tr>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/list_light.png" width="200" alt="Article list: illustrated cards, light theme" /><br /><sub><b>Article list — light</b></sub></td>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/article_light.png" width="200" alt="Reader page laid out like a magazine page, light theme" /><br /><sub><b>Reader — light</b></sub></td>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/list_dark.png" width="200" alt="Article list, dark theme" /><br /><sub><b>Article list — dark</b></sub></td>
    <td align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/article_dark.png" width="200" alt="Reader page, dark theme" /><br /><sub><b>Reader — dark</b></sub></td>
  </tr>
</table>

---

## Install

Download the latest APK from the [Releases page](https://github.com/agaruppa/mynews/releases/latest) and open it on the device (Android 11 / API 30 or newer). You may need to allow installation from unknown sources.

The app is also published in the project's own F-Droid repository: <https://agaruppa.github.io/fdroid/repo> — add that address in F-Droid under Settings → Repositories to get updates from there.

The APK is signed with a project-specific key. Builds of the upstream app cannot be installed over it, and vice versa — export your subscriptions first if you are migrating.

> [!NOTE]
> Release 0.5.53 was withdrawn: it crashed on launch after the update (`SQLiteException: Can't downgrade database from version 38 to 37`). 0.5.54 supersedes it and installs over it without losing data.

## Build

Requirements: JDK 21, Android SDK with `compileSdk 37` and build-tools 37.

```sh
./gradlew :app:assembleFreeRelease
```

The `free` flavour is the one used for the released APK: no Firebase, no Crashlytics, no analytics. Signing is configured through `secrets.properties` (not tracked), with `store_password`, `key_alias` and `key_password`, pointing at a keystore of your own.

`versionName` and `versionCode` in `app/build.gradle.kts` are **release-time values, not source values**. They are written by `scripts/bumpver update --tag=final` (driven by `bumpver.yml`), which bumps the version, commits it and tags the release. The `main` branch therefore keeps the old placeholder `0.3.1` / `1` — that is expected and not a stale version: the published version lives in the release tag and in `qa/*` branches, not in `main`.

## Releases

Releases are cut by CI. Push a tag (any tag except `*-nightly`) and the `Create Release` GitHub Actions workflow builds the signed `free` release APK (fastlane `github_release` → `./gradlew clean assembleFreeRelease`) and publishes a GitHub release for that tag; if a release for the tag already exists, the workflow skips the build. Signing and Firebase config come from repository secrets: `ENCODED_RELEASE_KEYSTORE` (base64 of the release keystore), `PROP_KEY_ALIAS`, `PROP_KEY_PASSWORD`, `PROP_STORE_PASSWORD` and `ENCODED_GOOGLE_SERVICES` (base64 `google-services.json` — the `free` flavour ships no Firebase, but the make target writes the file before the build). The workflow uploads the APK as `app-free-release.apk`; the asset on the release page is published as `mynews-<version>.apk` (renamed by hand where CI uploaded the raw artifact name).

## Changes and source

The modifications are published in this repository, as required by the GPL. Changes made in 2026 are tracked in the commit history of the `main` branch, starting from the upstream tag `2026.11.1217`.

## License

GNU General Public License v3.0. See [LICENSE](LICENSE). Copyright of the original work belongs to its authors; modifications are distributed under the same licence.
