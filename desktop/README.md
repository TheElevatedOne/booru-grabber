# Booru Grabber (desktop)

![Static Badge](https://img.shields.io/badge/CLAUDE-VIBECODED?style=for-the-badge&logo=claude&label=VIBECODED&labelColor=%23333333&color=%23de7356) [![AUR Version](https://img.shields.io/aur/version/booru-grabber-bin?style=for-the-badge&logo=archlinux)](https://aur.archlinux.org/packages/booru-grabber-bin) [![AUR Version](https://img.shields.io/aur/version/booru-grabber-git?style=for-the-badge&logo=archlinux)](https://aur.archlinux.org/packages/booru-grabber-git)

<p align="center"><img src="data/icons/hicolor/128x128/apps/booru-grabber.png" alt="Booru Grabber icon" width="128"></p>

A Linux and Windows program that searches imageboards and boorus (Danbooru, Gelbooru, e621, Pixiv, …) and downloads images
with filenames built from their tags. It also downloads whole creators from Kemono-style archives (kemono, coomer,
cum.st, pawchive): paste the creator's link as the search. Written in C++ with GTK 4 (no libadwaita).

> [!NOTE]
> This is the desktop half of the [Booru Grabber repository](../README.md). The Android app is in
> [`mobile/`](../mobile/README.md); both share one version number and one release.

![Search tab with the tag sidebar and a grid of results from safebooru.org](docs/screenshots/search.png)

| Part | Binary / file | Use it for |
|---|---|---|
| GUI | `booru-grabber` | Searching in tabs, viewing, downloading, favorites and monitors |
| CLI | `booru-grabber-cli` | Scripts: counts, tag lists, image URLs, JSON and downloads |
| Library | `libbooru-grabber.so.1` | Shared by both; not a public API |

## Features

- **33 preset sites from 24 sources**: Danbooru, Gelbooru, Moebooru (yande.re, konachan), e621, Philomena
  (Derpibooru), Shimmie (rule34.paheal), Sankaku (Sankaku Channel, Idol Complex), FurAffinity, Pixiv, DeviantArt,
  ArtStation, Reddit, Zerochan, Wallhaven, Kemono (kemono, coomer, pawchive), cum.st and more. Add your own
  instance of any engine in **Sites → Add site**. `booru-grabber-cli --list-sites` prints them.
- **Creator downloads**: on Kemono-style archives, search with a creator's link
  (`https://kemono.cr/patreon/user/123`) to list all their posts, or a post's link for its files. On FurAffinity,
  a gallery or scraps link (`https://www.furaffinity.net/gallery/aomori/`) lists only that user's submissions.
- **Your browser session**: sites behind a sign-in, Cloudflare or DDoS-Guard check work with the cookies and
  User-Agent of your browser, imported from a HAR capture or a cookies.txt file. See [Signed-in sites](#signed-in-and-protected-sites).
- **Filenames from tokens**: `%artist%/%copyright%/%md5%.%ext%`, with conditionals, per-type rules for
  missing or multiple tags, custom tokens and JavaScript. See [docs/filenames.md](docs/filenames.md).
- **Search tabs**: several sites per tab with merged results, post-filters (`width:>=1920 -rating:explicit`),
  blacklists, tag completion, and tabs restored on start.
- **Downloads**: a download queue that resumes after a restart, an MD5 database to skip images you already have,
  and optional conversion (WebM → MP4, ugoira) via ffmpeg and metadata via exiftool.
- **Favorites and monitors**: favorite searches with thumbnails, and monitors that check them on a timer, notify
  you and can download new images.
- **Viewer**: zoom and pan, animated GIF/APNG/WebP, WebM/MP4 through GStreamer, tag and info panel, slideshow.
- **Follows the GTK theme**: colours come from the theme (pywal themes included), corners are square and the
  window has no client-side title bar.
- **Three ways to install**: system packages, a standalone folder that keeps everything next to it, or an
  AppImage.

## Installation

### Arch Linux (AUR)

| Package | Description |
|---|---|
| [`booru-grabber-bin`](https://aur.archlinux.org/packages/booru-grabber-bin) | Prebuilt x86_64 binaries from the GitHub release |
| [`booru-grabber-git`](https://aur.archlinux.org/packages/booru-grabber-git) | Built from the latest commit |

```sh
paru -S booru-grabber-bin   # or booru-grabber-git
```

Both can be installed next to the Qt version: every file and folder is named `booru-grabber`.

### Release files

Each [release][releases] has four x86_64 desktop builds (and the Android APK, see [`mobile/`](../mobile/README.md)). The Linux tarballs use the system's GTK 4, libsoup 3, libxml2,
SQLite and gdk-pixbuf; the AppImage and the Windows zip bundle them.

| File | Install | Profile kept in |
|---|---|---|
| `booru-grabber-<version>-linux-x86_64.tar.gz` | `/usr` layout, built on Arch | `~/.config`, `~/.local/share` (see [Files](#files)) |
| `booru-grabber-<version>-portable-x86_64.tar.gz` | Extract anywhere, run `./booru-grabber` | `profile/` next to the program |
| `Booru_Grabber-<version>-x86_64.AppImage` | `chmod +x`, run it | `~/.config`, `~/.local/share` |
| `booru-grabber-<version>-windows-x86_64.zip` | Extract, run `Booru Grabber\bin\booru-grabber.exe` | `%LOCALAPPDATA%\booru-grabber`, or `bin\profile` with an empty `portable` file in `bin` |

```sh
# System-wide, from the tarball
tar -xzf booru-grabber-1.0.0-linux-x86_64.tar.gz
cd booru-grabber-1.0.0-linux-x86_64
sudo cp -r bin lib share /usr/local/ && sudo cp -r etc/booru-grabber /etc/

# Standalone folder, e.g. on a USB drive
tar -xzf booru-grabber-1.0.0-portable-x86_64.tar.gz
./booru-grabber-1.0.0-portable-x86_64/booru-grabber
```

The tarball also needs `quickjs-ng`; the portable folder bundles it.

On Windows (10 or 11, x86_64) the window follows **Settings → Personalization → Colors → Choose your app mode**:
light or dark Adwaita, switching while the program runs. `booru-grabber-cli.exe` is in the same `bin` folder.
The Windows build is made in MSYS2 (UCRT64) by `packaging/windows/make-windows-zip.sh`.

## Building

Requirements: a C++17 compiler, CMake 3.16+, GLib 2.74+, GTK 4.14+, libsoup 3, libxml2, SQLite 3, gdk-pixbuf,
nlohmann-json 3.9+, quickjs-ng (downloaded and built if missing), and TypeScript 5.9+ (`tsc`, or `npm` to fetch
it) to compile the site sources. Optional: GStreamer 1.x for video, WebKitGTK 6.0 for the sign-in window, Catch2 3 for
the tests.

```sh
# Arch
sudo pacman -S --needed base-devel cmake ninja gtk4 libsoup3 libxml2 sqlite gdk-pixbuf2 nlohmann-json quickjs-ng \
  typescript gstreamer gst-plugins-base-libs webkitgtk-6.0 catch2
```

```sh
git clone --recursive https://github.com/TheElevatedOne/booru-grabber.git
cd booru-grabber/desktop
cmake -S . -B build -G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX=/usr
cmake --build build
ctest --test-dir build        # unit tests and every site source against its sample pages
sudo cmake --install build
```

The build tree runs without installing: `./build/bin/booru-grabber`.

| CMake option | Default | Effect |
|---|---|---|
| `BOORU_GRABBER_GUI` | `ON` | Build the GTK interface |
| `BOORU_GRABBER_TESTS` | `ON` | Build the tests (needs Catch2 3) |
| `BOORU_GRABBER_TRAY` | `ON` | Tray icon (StatusNotifierItem, Linux only) |
| `BOORU_GRABBER_PORTABLE` | `OFF` | Install as one self-contained folder that keeps its profile inside |
| `BOORU_GRABBER_RELOCATABLE` | `ON` | `$ORIGIN`-relative RPATH, so the installed tree can be moved |
| `BOORU_GRABBER_FETCH_QUICKJS` | `ON` | Download quickjs-ng when it isn't installed |

`packaging/` has the scripts that make the release files: `make-release-tarball.sh`, `make-portable.sh` and
`build-appimage.sh`.

## Usage

Type tags in a search tab and press <kbd>Enter</kbd>. Click the site button to choose which sites to search.
Click a thumbnail to open the viewer, middle-click it to add it to the downloads, and <kbd>Ctrl</kbd>+click to
select several. **Get page**, **Get all** and the ✓ button (get selected) add images to the **Downloads** tab,
where **Start** downloads them. Right-click a tag for favorites, blacklist and ignore.

| Action | Shortcut |
|---|---|
| New tab / reopen closed tab / close tab | <kbd>Ctrl</kbd>+<kbd>T</kbd> / <kbd>Ctrl</kbd>+<kbd>Shift</kbd>+<kbd>T</kbd> / <kbd>Ctrl</kbd>+<kbd>W</kbd> |
| Next / previous tab | <kbd>Ctrl</kbd>+<kbd>Tab</kbd>, <kbd>Ctrl</kbd>+<kbd>PgDn</kbd> / <kbd>Ctrl</kbd>+<kbd>Shift</kbd>+<kbd>Tab</kbd>, <kbd>Ctrl</kbd>+<kbd>PgUp</kbd> |
| Focus the search field / search again | <kbd>Ctrl</kbd>+<kbd>L</kbd> / <kbd>F5</kbd> |
| Show or hide the sidebar | <kbd>F9</kbd> |
| Settings / quit | <kbd>Ctrl</kbd>+<kbd>P</kbd> / <kbd>Ctrl</kbd>+<kbd>Q</kbd> |
| Viewer: next / previous image | <kbd>→</kbd> / <kbd>←</kbd> |
| Viewer: save / save and close / save as | <kbd>Ctrl</kbd>+<kbd>S</kbd> / <kbd>Ctrl</kbd>+<kbd>W</kbd> / <kbd>Ctrl</kbd>+<kbd>Shift</kbd>+<kbd>S</kbd> (add <kbd>Alt</kbd> to save to the favorites folder) |
| Viewer: zoom in / out / toggle fit | <kbd>+</kbd> / <kbd>-</kbd> / <kbd>0</kbd> |
| Viewer: details panel / fullscreen / slideshow or pause video | <kbd>D</kbd> / <kbd>F11</kbd> / <kbd>Space</kbd> |
| Viewer: copy the image URL | <kbd>Ctrl</kbd>+<kbd>C</kbd> |

![Viewer with an image, its tags and its information](docs/screenshots/viewer.png)

### Command line

```sh
booru-grabber-cli -t "cat_ears rating:general" -s safebooru.org --return-count
```

```text
95358
```

```sh
booru-grabber-cli -t "cat_ears rating:general" -s safebooru.org -m 3 -l ~/Pictures/cats -f "%copyright%/%md5%.%ext%" --download
```

```text
[1/3] saved: ~/Pictures/cats/arknights/aafb85d1261beca56442277347b82555.jpg
[2/3] saved: ~/Pictures/cats/dungeon meshi/bfca7985836dd78d6e9a90a049ae1fa2.png
[3/3] saved: ~/Pictures/cats/blue archive/5fe31dbf32047127d5999bedabe0cb9e.jpg
Downloaded 3, already existed 0, ignored 0, not found 0, errors 0
```

Add `--tags-file` to also write `aafb85d1261beca56442277347b82555.txt` with the file's tags separated by commas
(`1girl, animal_ears, cat_ears, …`). In the GUI it's **Settings → Saving → Tag files**, where you can also change the
separator and replace underscores with spaces. Files without tags (Kemono-style posts) get no text file.

To leave some file types out, add `--skip-ext=mp4,webm,gif`, or fill **Settings → Saving → Don't download these file
types**. Skipped files count as ignored.

The options are those of the original Qt CLI, and its two-letter forms (`-rc`, `-rt`, `-tb`, …) still work:

```text
$ booru-grabber-cli --help
Usage:
  booru-grabber-cli [OPTION…] - download images from boorus and imageboards

Application Options:
  -t, --tags=TAGS                       Tags to search for
  -s, --sources=SITES                   Source websites (space or comma separated)
  -p, --page=N                          Starting page (default 1)
  -m, --max=N                           Maximum number of returned images
  -i, --perpage=N                       Images per page (default 20)
  -l, --location=PATH                   Folder to save images in (default: Save/path setting)
  -f, --filename=FORMAT                 Filename format (default: Save/filename setting)
  -u, --user=USER                       Username to log into the sources
  -w, --password=PASSWORD               Password to log into the sources
  -b, --blacklist                       Download blacklisted images
  --tags-blacklist=TAGS                 Tags to remove from results (-tb)
  -r, --postfilter=FILTER               Filter results
  -n, --no-duplicates                   Remove duplicates from results
  -d, --debug                           Show debug messages
  --tags-min=N                          Minimum count for tags to be returned (-tm)
  --tags-format=FORMAT                  Format for returned tags (-tf, default "%tag\t%count\t%type")
  --ignore-error                        Don't exit on error
  --proxy=[user:password@]host:port     Use the given proxy
  --no-login                            Disable auto login
  -j, --json                            Output results as JSON
  --load-details                        Load the details page of each result
  --get-details=URL                     Parse the details of the given image page
  --load-tag-database                   Load the tag database of the given sources
  --return-count                        Return the total image count (-rc)
  --return-tags                         Return the tags of a search (-rt)
  --return-pure-tags                    Return the tag list of the sources (-rp)
  --return-images                       Return the found images (-ri)
  --download                            Download the found images
  --skip-ext=mp4,gif,...                Don't download files with these extensions
  --tags-file                           Save the tags of each downloaded file in a .txt file next to it
  --list-sites                          List the configured sites and their sources
  --import-session=FILE                 Use your browser's cookies and User-Agent for the -s sites (HAR capture or cookies.txt) and exit
  --import-browser=BROWSER[:PROFILE]    Read the -s sites' cookies straight from an installed browser (see --list-browsers) and exit
  --list-browsers                       List the browser profiles --import-browser can read
  --profile=DIR                         Keep all settings and data in this directory
  --portable                            Keep settings and data next to the program
  --import-profile=DIR                  Import a profile of the original Qt program and exit
  -v, --version                         Show the version
```

The GUI takes `--profile`, `--portable`, `--import-profile`, `--minimize` and `-d`. Links passed to it open in a
new search tab. Both programs ship completions for bash, zsh and fish (site names complete after `-s`).

### Signed-in and protected sites

Some sites only show everything, or anything, to a browser that is signed in or has passed a Cloudflare or
DDoS-Guard check (Sankaku Channel originals, FurAffinity, pawchive). Booru Grabber can use a browser session for
such a site, in **Sites → Settings → Network → Browser session**:

| Way | How | Works with |
| --- | --- | --- |
| **Import cookies** | Open the site in your browser (sign in if you want), pick that browser profile, click **Import cookies** | Linux: Firefox, LibreWolf, Zen, Floorp, Waterfox, Chromium, Chrome, Brave, Vivaldi, Edge. Windows: Firefox and its forks; Chromium-based browsers only if they don't use app-bound encryption (Chrome, Brave and Edge 127+ do) |
| **Sign in…** | Sign in or pass the check in Booru Grabber's own browser window, then click **Use this session** | Linux builds with WebKitGTK (Arch packages; not the AppImage or Windows) |
| **From file…** | Developer tools (<kbd>F12</kbd>) → **Network** → right-click → **Save all as HAR**, or a cookies.txt export | Everywhere |

From the command line:

```sh
booru-grabber-cli --list-browsers
booru-grabber-cli -s www.furaffinity.net --import-browser firefox          # first Firefox profile
booru-grabber-cli -s pawchive.pw --import-browser chromium:Default
booru-grabber-cli -s www.furaffinity.net --import-session ~/Downloads/www.furaffinity.net.har
```

Only the cookies for that site's domain and the browser's User-Agent are kept, in the site's settings. Chromium's
cookie key comes from the system keyring (GNOME Keyring, KeePassXC; KWallet isn't supported). The sign-in window
keeps its own browser profile in the data folder (`webkit/`), so you stay signed in there. A HAR file contains your
session: keep it private and delete it afterwards. Cloudflare checks that also look at the TLS connection, like
rule34.xxx's, still refuse Booru Grabber; rule34.xxx and gelbooru.com take your user ID and API key (from the
site's account options page) in **Sites → Settings → Login** instead.

## Files

| What | Where |
|---|---|
| Settings (`settings.ini`, per-site `sites/<source>/<site>/settings.ini`) | `$XDG_CONFIG_HOME/booru-grabber` (`~/.config/booru-grabber`) |
| Favorites, monitors, history, download queue, MD5 database, cookies, blacklist, user sources | `$XDG_DATA_HOME/booru-grabber` (`~/.local/share/booru-grabber`) |
| HTTP cache (thumbnails included), files open in the viewer | `$XDG_CACHE_HOME/booru-grabber` |
| Log (`logs/main.log`) | `$XDG_STATE_HOME/booru-grabber` |
| System defaults | `/etc/booru-grabber/settings.ini`, then `$XDG_CONFIG_DIRS/booru-grabber/settings.ini` |
| Site sources | `/usr/share/booru-grabber/sites` |
| Downloads, when no folder is set | `$XDG_PICTURES_DIR/booru-grabber` |

Settings missing from your `settings.ini` come from the system defaults, so an administrator or a package can
change the defaults in `/etc`.

`--profile DIR` or `BOORU_GRABBER_PROFILE=DIR` keeps everything in one folder instead. The portable build does
the same with `profile/` next to the program; a file named `portable` next to the binary, `--portable` or
`BOORU_GRABBER_PORTABLE=1` turn this on for any build.

### Importing a profile of the Qt version

Nothing is read from the Qt version's profile (`~/.config/Bionus/Grabber`) unless you ask. **File → Import old
profile…** or `booru-grabber --import-profile ~/.config/Bionus/Grabber` copies its settings, favorites, monitors,
view-later and blacklist lists, MD5 database, per-site settings and tag databases. Files that would be replaced
are kept as `.bak`, and the old profile isn't changed. Its `grabber:` post-filters and `%grabber…%` tokens become
`app:` and `%app…%`.

## Differences from the Qt version 7.14

- Linux and Windows. The macOS and Android builds, the QML interface, translations and Qt themes are gone.
- No usage statistics, updater or source registries; sources ship with the program.
- Removed: MySQL/PostgreSQL commands (SQLite stays), the "shut down after downloads" options, and the Gfycat,
  Hentai Cosplays, Slushe, Tumblr and Twitter sources, which were disabled upstream.
- Sankaku, FurAffinity, coomer, pawchive and cum.st are back or new, Kemono search was rewritten, and the
  `grabber:` meta-tag and `%grabber%` tokens are now `app:` and `%app%`.
- About 20 bugs are fixed, from HTML pages truncated before parsing to endless retries and downloads looping on
  sites that ignore the page number. The full list is in [CHANGELOG.md](CHANGELOG.md).

## Reporting bugs

Open an [issue][issues] with the steps to reproduce, the site and search, and the log from
`~/.local/state/booru-grabber/logs/main.log` (run with `-d` for more detail). Site breakage is usually a change on
the site's side: say which source and when it last worked.

## License

Apache-2.0, see [LICENSE](../LICENSE) and [NOTICE](NOTICE). A rewrite of an [earlier Qt program][upstream] by Bionus
and its contributors, whose icons and site sources it keeps (credited in NOTICE). Not affiliated with that
project or with any of the sites.

[upstream]: https://github.com/Bionus/imgbrd-grabber
[releases]: https://github.com/TheElevatedOne/booru-grabber/releases
[issues]: https://github.com/TheElevatedOne/booru-grabber/issues
