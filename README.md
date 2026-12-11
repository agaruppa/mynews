# My News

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
- **About screen cleaned up**: donation links, project websites and marketing lines removed; the GPL attribution line to the upstream project is kept.
- **Saved images** go to `Pictures/My News`.
- **Crash log export** writes `mynews_crash_logs.txt`; nothing is sent anywhere automatically — the file is created locally and you choose the recipient through Android's share sheet.

## Install

Download `MyNews-0.3.1.apk` from the [Releases](../../releases) page and open it on the device (Android 11 / API 30 or newer). You may need to allow installation from unknown sources.

The APK is signed with a project-specific key. Builds of the upstream app cannot be installed over it, and vice versa — export your subscriptions first if you are migrating.

## Build

Requirements: JDK 21, Android SDK with `compileSdk 37` and build-tools 37.

```sh
./gradlew :app:assembleFreeRelease
```

The `free` flavour is the one used for the released APK: no Firebase, no Crashlytics, no analytics. Signing is configured through `secrets.properties` (not tracked), with `store_password`, `key_alias` and `key_password`, pointing at a keystore of your own.

## Changes and source

The modifications are published in this repository, as required by the GPL. Changes made in 2026 are tracked in the commit history of the `main` branch, starting from the upstream tag `2026.11.1217`.

## License

GNU General Public License v3.0. See [LICENSE](LICENSE). Copyright of the original work belongs to its authors; modifications are distributed under the same licence.
