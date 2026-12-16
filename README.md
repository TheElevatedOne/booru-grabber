# Booru Grabber

![Static Badge](https://img.shields.io/badge/CLAUDE-VIBECODED?style=for-the-badge&logo=claude&label=VIBECODED&labelColor=%23333333&color=%23de7356) [![AUR Version](https://img.shields.io/aur/version/booru-grabber-bin?style=for-the-badge&logo=archlinux)](https://aur.archlinux.org/packages/booru-grabber-bin) [![AUR Version](https://img.shields.io/aur/version/booru-grabber-git?style=for-the-badge&logo=archlinux)](https://aur.archlinux.org/packages/booru-grabber-git)

<p align="center"><img src="desktop/data/icons/hicolor/128x128/apps/booru-grabber.png" alt="Booru Grabber icon" width="128"></p>

Booru Grabber searches imageboards and boorus (Danbooru, Gelbooru, e621, Pixiv, Kemono, …) and downloads images with
filenames built from their tags. It comes as a desktop program for Linux and Windows and as an Android app. Both run
the same site scripts and share one version number.

| Version | Runs on | Written in | Folder | Details |
|---|---|---|---|---|
| Desktop | Linux, Windows (x86_64) | C++17, GTK 4 (no libadwaita) | [`desktop/`](desktop) | [desktop/README.md](desktop/README.md) |
| Android | Android 10+ (arm64, armv7, x86_64) | Kotlin, Jetpack Compose, Material 3 | [`mobile/`](mobile) | [mobile/README.md](mobile/README.md) |

<p align="center">
  <img src="desktop/docs/screenshots/search.png" alt="Desktop: a search tab with the tag sidebar and a grid of results" width="58%">
  <img src="mobile/docs/screenshots/overview.png" alt="Android: search results, the image viewer, the search bar and the site picker" width="38%">
</p>

## What both versions do

- **33 preset sites**: Danbooru, Gelbooru, Safebooru, Rule34, Moebooru (yande.re, konachan), e621, Derpibooru,
  rule34.paheal, Sankaku Complex, Idol Complex, FurAffinity, Pixiv, DeviantArt, ArtStation, Zerochan, Wallhaven,
  Kemono (kemono, coomer, pawchive), cum.st and more. Add your own instance of any engine.
- **Creator downloads** from Kemono-style archives: search with a creator's link to get all their posts.
- **Filenames from tokens**: `%artist%/%copyright%/%md5%.%ext%`, with a folder per search by default.
- **Searches** across several sites at once, with post-filters (`width:>=1920 -rating:explicit`), blacklists,
  favorites and monitors that check saved searches on a timer.
- **Downloads** that resume after a restart and skip images you already have (MD5 database).

What differs: the desktop version has a command-line program (`booru-grabber-cli`), JavaScript filename tokens and
commands run after a download. The Android app signs in to Pixiv and Mastodon with OAuth, passes Cloudflare checks in a
hidden browser, and converts ugoira and WebM to MP4 on its own. Each README lists the details.

## Download

Every [release][releases] has all builds:

| File | For |
|---|---|
| `booru-grabber-<version>-linux-x86_64.tar.gz` | Linux, `/usr` layout (also the [`booru-grabber-bin`](https://aur.archlinux.org/packages/booru-grabber-bin) AUR package) |
| `booru-grabber-<version>-portable-x86_64.tar.gz` | Linux, one folder that keeps its profile inside |
| `Booru_Grabber-<version>-x86_64.AppImage` | Linux, any distribution |
| `booru-grabber-<version>-windows-x86_64.zip` | Windows x86_64 |
| `booru-grabber-<version>-android.apk` | Android 10+ |

On Arch Linux: `paru -S booru-grabber-bin` (or `booru-grabber-git` for the latest commit).

## Repository layout

| Path | Contents |
|---|---|
| `VERSION` | The version of both programs (`x.y.z`); CMake and Gradle read it, release tags match it |
| `desktop/` | The desktop program: CMake build, site sources, tests, packaging, AUR packages, `CHANGELOG.md` |
| `mobile/` | The Android app: Gradle build, site scripts copied from `desktop/`, `CHANGELOG.md` |
| `.github/workflows/build.yml` | Builds both on every push; a tag publishes the release with all files |

Build instructions: [desktop](desktop/README.md#building), [Android](mobile/README.md#building).

## Bugs and questions

Report bugs in the [issue tracker][issues]. Say which version you use (desktop or Android, and the version number),
the site and the search, and attach the log: **Log** tab on the desktop, **More → Log** in the app.

## License

Apache-2.0, see [LICENSE](LICENSE) and [desktop/NOTICE](desktop/NOTICE). Booru Grabber is a rewrite of an
[earlier Qt program][upstream] by Bionus and its contributors. It is not affiliated with that project or with any of
the sites.

[upstream]: https://github.com/Bionus/imgbrd-grabber
[releases]: https://github.com/TheElevatedOne/booru-grabber/releases
[issues]: https://github.com/TheElevatedOne/booru-grabber/issues
