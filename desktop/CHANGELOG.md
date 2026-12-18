# Changelog (desktop)

## 1.0.1

No changes to the desktop program. It shares its version number with the Android app, which changed its app id in
this release.

## 1.0.0

First release of Booru Grabber, a C++17 / GTK 4 rewrite of [Bionus' Qt program](https://github.com/Bionus/imgbrd-grabber)
7.14.0.

### Added

- A folder for each search (**Settings → Saving**, on by default): files go to a folder named after the search's first 5 tags inside the download folder, unless the Destination field is filled in. "Get all" over several sites skips the sites that found nothing.
- Sites that moved (chan.sankakucomplex.com, hijiribe/sonohara.donmai.us, api.rule34.xxx) keep their settings, sign-in and place in the picked sites under the new address.
- Blacklisted tags (one per line) are left out by the sites themselves with `-tag`, as many as each site's tag limit allows
  (**Settings → Tag lists**). Kemono, coomer, pawchive and cum.st search words: underscores become spaces there (switch in
  the site's settings).
- **Settings → Conversion**: WebP, PNG and AVIF images can be converted to JPEG, PNG or WebP with a quality setting, and
  "Write tags into images" puts the tags, artists, series and links into the EXIF fields (needs exiftool), like the Android app.
- Pause and resume a single batch from the Downloads tab's right-click menu; the other batches keep downloading.
- **Settings → Saving → Speed limits**: connections and seconds between requests for every site; FurAffinity, Pixiv, Sankaku,
  E-Hentai, Nijie, Kemono, DeviantArt and Newgrounds use slower recommended values, and a site's own values are only kept when
  they differ. Up to 16 images download at once (default 4), as in the Android app.
- Picking a site that only works with an account (Pixiv, Nijie…) asks you to sign in and opens its Login tab.
- Mastodon sign-in registers Booru Grabber on the server by itself, so no client ID has to be created and typed in.
- Cloudflare and DDoS-Guard checks are passed automatically in a hidden browser (WebKitGTK builds); a small window shows the
  check only when it wants a click and closes by itself (**Settings → Proxy → Browser checks**). Alpha Coders works again.
- FurAffinity signs in with a user name and password through its website form in a hidden browser (Login → Website); its
  captcha shows in a small window only when it wants a click. A refused password isn't tried again until it is entered again,
  other failed sign-ins wait 30 minutes.
- GTK 4 fixes: the Tags sidebar uses the full height again (it got only part of it and cut rows off), the search tab no
  longer stretches over the tab bar, the Sites button keeps its icon, and desktop sizes replace GTK 4's touch sizes: number
  fields without big -/+ buttons (mouse wheel and arrow keys still work), compact settings list and menu bar, classic
  scrollbars that stay visible.
- Favorite sites: **Sites → Choose sites… → Favorite** stars a site, and starred sites are listed first.
- With several sites in a search, each site's header has a download button for that site's page or all of it.
- A post whose files are missing (pawchive) is skipped after 3 failed files instead of waiting for every timeout.
- Site sources from the Android app: Sankaku Complex now www.sankakucomplex.com (originals without signing in), NHentai API v2, ArtStation search, Newgrounds Art rewrite, rule34.xxx through its website first, shima.donmai.us, konachan.net, and the new sources Pixilart and Alpha Coders. exhentai.org and Anime pictures are gone. Sources can be plain `model.js` files shared with the Android app.
- Sites can have their own icon (cum.st, pawchive.pw).
- Site requests can carry a value fetched first: a page's `<meta>` tag (`meta:<name>@<path>`) or a key of a POST answer (`token:<key>@<path>`), kept 15 minutes.
- **Settings → Saving → File types**: skip GIFs, videos, art program files (PSD, CLIP, KRA, XCF, SAI...), archives, audio or documents with one tick each, besides your own list of extensions.
- Right-click menus in the batch download window (copy link / page link / file path, open in the browser, open the file or its folder), the Downloads tab lists (start, edit, reset, remove, copy, open folder) and the Monitors tab. The Menu key opens them too.
- Browser sessions without exporting files: **Sites → Settings → Network → Import cookies** reads a site's cookies and the User-Agent straight from Firefox (and forks) or Chromium, Chrome, Brave, Vivaldi and Edge (Linux; on Windows only Firefox and browsers without app-bound encryption). **Sign in…** opens the site in a built-in browser window (WebKitGTK, Linux) and uses its session. CLI: `--import-browser=BROWSER[:PROFILE]`, `--list-browsers`.
- pawchive pacing, from what [Pawchive-Downloader](https://github.com/whyamihere773/Pawchive-Downloader) learned about the site: one file every 2.5 s across all its servers, 3 at once. Rate limits (HTTP 429/503) wait the server's `Retry-After` (or 20 s doubling up to 5 min), pause the whole site and never fall back to the thumbnail (site setting `download/retry_rate_limit`, 8 tries). A file pawchive hasn't copied yet (404) is fetched from the kemono.cr / coomer.st archive it came from, then tried twice more, then saved as its thumbnail. Sources can list other copies of a file as `file_url_alternatives`.
- pawchive rate limiting: its file servers answer 404 while they throttle, so a missing file is tried again up to 6 times after 30 s, 1, 2, 4, 8 and 10 min, and all of the site's downloads wait meanwhile. After that its thumbnail is saved instead. pawchive now downloads 4 files at once. Site settings `download/retry_not_found`, `download/retry_not_found_delay` and `download/thumbnail_fallback`; global **Settings → Save → Save the thumbnail when the original and sample are missing**. HTTP 429/503 also pause the site's downloads for 30 s.
- Batch downloads start after the first page instead of after listing up to 1,000 posts. pawchive/Kemono creator downloads use the JSON listing, which already holds every post's files, instead of one request per post (1,117 requests for a big creator). Posts without files are skipped.
- The CLI and monitors fall back to `%md5%.%ext%` when no filename is set.
- pawchive downloads work: its file servers refuse browser user agents, so file downloads now identify as Booru Grabber (new per-site setting `userAgent_image`). **Get selected** and **Get this page** download all files of a post with several files instead of its thumbnail.
- Batch download window: the total speed no longer goes negative when a download restarts.
- Downloads that fail with a timeout, a dropped connection or a server error (HTTP 5xx) are tried again, 3 times by default after 5, 10 and 15 s (**Settings → Save → Retries after a network error**).
- pawchive: opening a post with several files no longer logs two warnings each time (the HTML source, which can't open posts, is skipped).
- Several copies of the program can run at once, each with its own window. The first one keeps the saved tabs, download list, monitors and tray icon; later ones start with a fresh tab. Settings changed in any of them are merged when saved instead of overwriting each other.
- GTK 4 interface (no libadwaita) with the Qt version's layout: search tabs with a tags / favorites / view later / wiki sidebar,
  Favorites, Downloads, Monitors and Log tabs, image viewer, site and settings dialogs. Colours follow the
  GTK theme, corners are square and the window uses the compositor's decorations.
- Core library `libbooru-grabber.so` (GLib, libsoup 3, quickjs-ng, lexbor, libxml2, SQLite) shared by the
  GUI and the CLI.
- `booru-grabber-cli` with the options of the Qt version's CLI (`-t -s -p -m -i -l -f`, `--return-count`,
  `--return-tags`, `--return-pure-tags`, `--return-images`, `--download`, `--json`, `--load-details`,
  `--get-details`, `--load-tag-database`), plus `--list-sites`, `--profile`, `--portable`,
  `--import-profile` and `--import-session`.
- Bash, zsh and fish completions for both programs; `-s` completes the configured sites.
- Browser sessions: **Sites → Settings → Network → Import browser session…** and `--import-session FILE` take a
  site's cookies and User-Agent from a HAR capture or a cookies.txt file, for sites behind a sign-in or a
  Cloudflare / DDoS-Guard check (FurAffinity, Sankaku Channel originals, pawchive).
- Kemono-style archives: kemono.cr, coomer.st and pawchive.pw presets, and a new cum.st source. Searching with a
  creator's link (`https://kemono.cr/patreon/user/123`, `fansly/user/456`) lists all their posts, a post's link
  lists its files; each file of a post is downloaded. Sources can opt into handling pasted links (`search.urls`).
- Sankaku source for Sankaku Channel and Idol Complex through their current JSON API, with cursor paging,
  OAuth2 login (per-site `login/tokenUrl`) and signed original file URLs.
- Windows build (`booru-grabber-<version>-windows-x86_64.zip`, made in MSYS2 UCRT64): GTK runtime, HTTPS, image
  loaders and GStreamer bundled; light or dark following Windows' app mode; Windows file name rules (`<>:"|?*`,
  `CON`, trailing dots); profile in `%LOCALAPPDATA%\booru-grabber` or next to the program with a `portable` file.
- New icon: a stack of pictures with a download badge.
- Closer to the Qt version's main window: search tabs come before Favorites / Downloads / Monitors / Log, each site's
  results start with "<site> - Page 1 of 10,437 (20 of 208,730)" or "No result", the tag list is sorted by
  frequency, a **Destination** panel (folder, filename, Reset / Save) sits under it, and the bottom bar has
  **Monitor**, **Get selected**, **Get this page** and **Get all**.
- **Batch download** window when downloads start: overall and current-file progress, one row per file (status, batch,
  URL, size, speed, progress), follow, copy links, "When the download is finished", Pause / Cancel.
- Tag files: **Settings → Saving → Tag files** and `--tags-file` save a `.txt` file next to each download, with
  the same name and the file's tags separated by `, ` (separator and underscores configurable).
- File type filter: **Settings → Saving → Don't download these file types** and `--skip-ext=mp4,gif` skip files with
  those extensions.
- FurAffinity preset (www.furaffinity.net); a pasted gallery, scraps or user link lists that user's submissions.
- rule34.xxx and gelbooru.com API errors say where to set the user ID and API key they now require.
- Three install modes from one build: an FHS install (`/usr/bin`, `/usr/lib`, `/usr/share/booru-grabber`,
  `/etc/booru-grabber`), a standalone directory (`packaging/make-portable.sh`, profile kept next to the
  program) and an AppImage (`packaging/build-appimage.sh`).
- Settings in `$XDG_CONFIG_HOME/booru-grabber`, data in `$XDG_DATA_HOME/booru-grabber`, cache in
  `$XDG_CACHE_HOME/booru-grabber`, logs in `$XDG_STATE_HOME/booru-grabber`, system defaults in
  `/etc/booru-grabber/settings.ini` and `$XDG_CONFIG_DIRS`.
- `--import-profile DIR` and *File → Import old profile…* copy settings, favorites, lists, the MD5
  database, monitors, per-site settings and tag databases from a profile of the Qt version. Nothing is imported
  automatically and the old profile is never modified.
- Video playback through GStreamer (no GTK video sink plugin needed), optional tray icon as a
  StatusNotifierItem (no extra library), desktop notifications for monitors.
- `pixiv://` links are handled by the desktop file, so Pixiv's PKCE login works on Linux (it was Windows only).
- File type detection for WebP, AVIF, HEIC, JPEG XL and ZIP when fixing wrong extensions.
- Sources are compiled with TypeScript 5.9 or 6 (ES2020 target) and checked by the C++ test suite against
  their sample pages.

### Changed

- Downloads without a configured folder go to `$XDG_PICTURES_DIR/booru-grabber` instead of the working directory.
- Files being viewed are stored in the cache directory instead of `$XDG_RUNTIME_DIR` (which is in RAM).
- The download list (`restore.igl`), favorites, monitors and history keep the Qt version's JSON formats; the
  settings keep its INI format.
- The `grabber:` meta-tag (`-grabber:downloaded`) and the `%grabber%`, `%grabber_version%`, `%grabber_branch%`
  tokens are now `app:`, `%app%`, `%app_version%` and `%app_branch%`; imported profiles are converted. The
  sources' JavaScript helper object is `BooruGrabber` and the default User-Agents say `BooruGrabber/<version>`.
- Search results link to the site's web page (`%url_page%`, "Open in browser") instead of a JSON API URL;
  details are still loaded from the API.
- A single HTTP session with a persistent cookie jar and a 64 MB HTTP cache replaces the per-site Qt
  network managers; per-site concurrency and throttling are kept.

### Fixed

- Sankaku Complex and Idol Complex sign-in trades the login token for the API token (`/sso/token-exchange`) like
  the sites' own apps, so signed-in searches use your account. Failed sign-ins show the site's reason.

- Quitting after the batch download window was opened crashed ("core dumped"): the window was freed after the download queue.
- Doubled extensions in filenames (`a.jpeg.jpg`, `a.png.png`, `a.txt.jpg`) become one, and `%filename%` no longer keeps the original name's extensions.
- pawchive: when the kemono/coomer archive copy of a missing file can't be reached (its file servers time out on some networks), it is given up at once and not tried again for other files, instead of three network retries per file.
- File and folder dialogs use the desktop's file chooser portal (KDE, GNOME, Beluga...) instead of GTK's own, and the folder picker starts in the current folder instead of Recent.
- Window classes (Wayland app_id) follow the app name: `booru-grabber` for the main window, `booru-grabber-batch`, `booru-grabber-viewer`, `booru-grabber-login` and `booru-grabber-dialog` for the others, so window rules can tell them apart.
- Batch download window: "Follow downloaded files" no longer pulls the list down while you look at other rows. It stops when you scroll away or select rows and starts again when you scroll back to the latest file.
- Kemono-style sites with tag files or a blacklist turned on: every file failed with "details error" (with nothing in the log), because the post page was loaded for tags these sites don't have.
- A file whose header shows another extension is no longer an "Error renaming" when the file with the right extension already exists with the same contents: the duplicate is removed.
- HTML pages with non-ASCII text were truncated before parsing (UTF-16 lengths passed for UTF-8 data), and
  every parsed page, CSS selector and text extraction leaked memory.
- Comma-separated CSS selectors (`.cn, .cs`) returned the same node several times.
- Pages, image details and images that got HTTP 429/503/509 were retried forever; they now retry up to 3–5 times.
- Downloads hung when a site had no details API (loading the details never finished).
- Downloading a search looped forever on sites that ignore the page parameter; result packs now stop when a
  page only returns images already seen.
- Logging in again or reloading a page connected its handlers once more each time, running them several times.
- The concurrency counter of the network queue could exceed the limit or stall the queue.
- Monitors saved their downloads in the working directory (the path was read from `save/path` instead of `Save/path`).
- URL login fields (API keys, passwords) and OAuth2 refresh requests were not URL-encoded.
- OAuth2: the refresh token's validity was checked against the access token's expiration, token expirations
  inside JWTs were never read (base64 instead of base64url), and tokens were written to the log.
- `md5:` request headers hashed the prefix along with the value.
- Tag database lookups built SQL from tag names, failing on quotes.
- Advanced post-filters and blacklists using JavaScript crashed; `%token%:value` filters wrote to a stray
  default settings file.
- The thumbnail colour of images without a parent page (restored downloads) crashed the program.
- `%num:noext%` picked a wrong number when existing files had another extension, and kept tokens lost the
  separators between their options.
- File sizes were shown with floating-point noise (`3.0299999999999998 MiB`).
- The CLI hung instead of exiting when no `-s` site was valid.
- Dates with half-hour offsets (`+0530`) were shifted by 5.3 hours.
- File sizes written as `KiB`/`MiB` were not understood by filters.
- Failed copies and cross-filesystem moves were reported as saved.
- Tag commands applied SQL escaping to shell commands and none to SQL queries.
- The main window could not be narrower than about 1580 px, and the sidebar could collapse to an invisible 1 px
  strip that was saved and restored on every start.
- "Keep N, then add text" always kept one tag: the settings had no field for its own N.
- Images with medias that only give a width (booru.io) got no file URL, and result packs treated every image
  without an ID or MD5 as the same image.
- Sites were contacted with empty login forms when no account was configured.
- Loading the next page of a search on sites that page by cursor (e-hentai) failed with "You need valid previous
  page information": the page URL was computed before the previous page was known.
- rule34.paheal.net returned no images after a change of its thumbnail markup, and returned MD5s with a leading `/`;
  its post pages gave no tags and no file URL, and its search pages no tag list.
- e621 searches showed "Page 1 of ?": the preset now reads the HTML listing first, which gives the page count and
  the tags' site-wide counts and types (the JSON API gives neither).
- e621's HTML API found no images and no tags in its current markup (posts as `data-*` attributes).
- FurAffinity post pages gave no file URL and no date after a markup change.
- Kemono search failed with "The JSON API does not support arbitrary search" and its HTML fallback found nothing.
- Next-page URLs given by a source (cursor paging) were ignored when the next page was created, and lost the
  source's request headers.
- Files of one post sharing the post's ID were treated as one image.
- zerochan.net answered every request with its browser check (a project User-Agent is now sent).
- safebooru.org, yande.re, konachan.com, rule34.paheal.net, rule34.us, kemono.cr, pawoo.net, Newgrounds and the
  Danbooru mirrors were contacted over HTTP first.

### Removed

- macOS and Android builds, the QML interface, the crash reporter, translations and Qt themes.
- Usage statistics (Google Analytics), the program updater and source registries (sources ship with the program).
- MySQL/PostgreSQL commands (SQLite databases remain), OAuth 1 (no source used it), Windows file properties,
  and the "shut down / open CD tray after downloads" options.
- The Gfycat, Hentai Cosplays, Slushe, Tumblr and Twitter sources, which were already disabled upstream.
- The behoimi.org and tentaclerape.net presets: both sites are gone.
