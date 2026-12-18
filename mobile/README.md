# Booru Grabber for Android

![Static Badge](https://img.shields.io/badge/CLAUDE-VIBECODED?style=for-the-badge&logo=claude&label=VIBECODED&labelColor=%23333333&color=%23de7356)

<p align="center"><img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" alt="Booru Grabber app icon" width="128"></p>

An Android app that searches imageboards and boorus (Danbooru, Gelbooru, e621, Pixiv, Hitomi, …) and downloads images
with filenames built from their tags. It is a port of the desktop [Booru Grabber](../desktop/README.md) to Kotlin and Material 3,
and it runs the desktop version's site scripts unchanged.

> [!NOTE]
> This is the Android half of the [Booru Grabber repository](../README.md). The desktop program (Linux and Windows,
> GTK 4) is in [`desktop/`](../desktop/README.md); both share one version number and one release.

![Search results from two sites, the image viewer, the search bar with its site chips, and the site picker](docs/screenshots/overview.png)

| Part | Path | Use it for |
|---|---|---|
| App | `app/src/main/kotlin/` | Jetpack Compose UI, search, downloads, monitors, sign-in, Cloudflare checks |
| Site scripts | `app/src/main/assets/sites/` | One `model.js` per source (from the desktop version), its sites and their defaults |
| JS engine | `app/src/main/cpp/` | QuickJS-ng with a small JNI bridge that runs the site scripts |
| Tools | `tools/sync-sites.sh` | Copies site scripts from a built desktop tree, keeping the ones updated here |
| Store texts | `fastlane/metadata/android/en-US/` | Title, descriptions, icon, screenshots and per-version changelogs (`changelogs/<versionCode>.txt`) for F-Droid repositories |

## Features

- **33 sites from 29 sources**: Danbooru (+ shima mirror), Gelbooru, Safebooru, Rule34.xxx, rule34.us, Moebooru
  (yande.re, konachan.com, konachan.net), e621, Derpibooru, rule34.paheal, Sankaku Complex, Idol Complex,
  FurAffinity, Pixiv, DeviantArt, ArtStation, Newgrounds Art, Pixilart, Alpha Coders, Zerochan, Wallhaven, booru.io,
  E-Hentai, nhentai, Hitomi, Nijie, Kemono (kemono, coomer, pawchive), cum.st and pawoo (Mastodon). Add your own
  instance of any engine with **More → Sites → +**.
- **Search like on the desktop**: several sites per tab, each in its own section that you can collapse, one page at a
  time with page buttons, tag sidebar, post-filters (`width:>=1920 -rating:explicit`), blacklists and favorites.
- **Downloads in the background**: a foreground service saves files while the app is closed, resumes after a
  restart, skips files you already have (MD5 database) and keeps per-site speed limits. Slower defaults are preset for
  sites that block fast clients (FurAffinity, Pixiv, Sankaku, E-Hentai, …).
- **A folder per search**: downloads from a search go into a folder named after its first 5 tags
  (`Pictures/Booru Grabber/hornet_(hollow_knight)/…`), so you only pick the base folder. Filenames use the desktop
  tokens (`%artist%/%md5%.%ext%`); **Settings → Saving → Filename** lists them all.
- **Sign-in without typing tokens**: Pixiv and Mastodon sign in on their own page in the app (OAuth), and the token
  renews itself. FurAffinity signs in with user name and password through its website form in a hidden browser. Sites
  with an API key ask for it in a pop-up when you pick them.
- **Cloudflare and DDoS-Guard checks** pass in a hidden in-app browser (Android WebView); only a check that wants a
  click shows a small pop-up, which closes by itself.
- **Conversions**: Pixiv ugoira → MP4, WebM → MP4 (Media3 Transformer), image format conversion, tags written into
  the image's metadata, and tag `.txt` files next to images.
- **Monitors**: saved searches checked on a timer (WorkManager), with a notification and optional download of new
  images.
- **Material 3**: dynamic colour, adaptive and themed icon, and the layout of apps like Mihon.

## Requirements

- Android 10 (API 29) or newer.
- arm64-v8a, armeabi-v7a or x86_64.
- Sites behind Cloudflare need the Android System WebView, which every phone has.

## Installation

Download `booru-grabber-<version>-android.apk` from the [latest release][releases] and open it on the phone (allow
installing from your browser or file manager when Android asks), or install it from a computer:

```sh
adb install booru-grabber-1.0.1-android.apk
```

On the first download the app asks to be left out of battery saving. Allow it, and on Xiaomi, Huawei, Oppo, Vivo or
Samsung phones also allow autostart in the screen the app opens, or the phone may stop downloads in the background.

## Quick start

1. **Browse** → the search icon → type tags (`scenery`, `hornet_(hollow_knight) -rating:explicit`) and pick sites
   with the **Sites** chip.
2. Tap an image to view it; the download button saves it. Long-press images to select several.
3. **⋮ → Download all…** queues the whole search, one batch per site; follow it in **Downloads**.
4. Sites with a lock need an account: tap the lock to sign in.

On Hitomi, search like on the site: `female:big_ass language:english -male:yaoi`, `artist:name`,
`orderby:popular orderbykey:week`.

## Signed-in and protected sites

| Site | How you sign in |
|---|---|
| Pixiv, Mastodon | **Sign in with …** opens the site's login page; the app keeps a token that renews itself |
| FurAffinity | User name and password; the app fills the website form in a hidden browser and signs in again when the session ends (6 months) |
| Sankaku Complex, Idol Complex | User name and password |
| Rule34.xxx, Gelbooru, e621, Danbooru | User name with password or API key, as the pop-up asks (optional; Rule34.xxx's API needs it, its website does not) |
| Any site | **Sign in on the website instead** opens it in the app's browser and keeps its cookies |

Cloudflare settings are in **Settings → Network**: turn the automatic check off, or set how many seconds it tries in
the background before the pop-up shows (15 by default).

## Building

You need JDK 21, the Android SDK (platform 37), NDK 28.2.13676358 and CMake (both from the SDK manager).

```sh
git clone https://github.com/TheElevatedOne/booru-grabber.git
cd booru-grabber/mobile
./gradlew assembleRelease   # app/build/outputs/apk/release/app-release.apk
./gradlew assembleDebug     # app id red.elevated.grabber.debug, installs next to the release
```

The release build is minified with R8. Without a release key it is signed with your debug key, so it installs over
earlier builds of the same machine only. To sign it with a release key, set `BOORU_KEYSTORE`,
`BOORU_KEYSTORE_PASSWORD`, `BOORU_KEY_ALIAS` and `BOORU_KEY_PASSWORD`, or put `storeFile`, `storePassword`, `keyAlias`
and `keyPassword` in `~/.android/booru-grabber/release.properties`. The APKs of the GitHub releases are signed with
the project's release key, so each release installs over the one before. The version comes from the `VERSION` file at
the top of the repository.

### Site scripts

The site scripts come from the desktop project. To refresh them from a built desktop tree:

```sh
tools/sync-sites.sh   # from ../desktop; needs build/share/booru-grabber there (cmake --build build)
```

Sources that were updated here first (Sankaku, NHentai, ArtStation, Newgrounds Art, Hitomi, …) are kept; the list
is at the top of the script. Hitomi's search runs in Kotlin (`net/Hitomi.kt`) because it reads binary index files;
its script asks the app for `hitomi-api://` addresses.

## Known limitations

- Not tested with real accounts: Pixiv, Mastodon, FurAffinity, Sankaku and Idol Complex sign-in, and ugoira → MP4.
- Reddit and Anime Pictures are not included; E-Hentai works without ExHentai.
- Tag `.txt` files go to `Download/Booru Grabber` when images are saved to the default Pictures folder, because
  Android keeps text files out of Pictures. Pick your own download folder to keep them next to the images.
- Running external commands after a download (a desktop feature) is not available.

## License

[Apache License 2.0](../LICENSE), like the desktop version. QuickJS-ng is MIT-licensed
([app/src/main/cpp/quickjs/LICENSE](app/src/main/cpp/quickjs/LICENSE)).

[releases]: https://github.com/TheElevatedOne/booru-grabber/releases/latest
