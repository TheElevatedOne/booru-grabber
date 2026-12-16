# Changelog (Android)

## 1.0.0

First release of Booru Grabber for Android, a Kotlin / Jetpack Compose port of the desktop program that runs its site
scripts unchanged. It shares its version number and release with the desktop program from now on.

### Added

- 33 sites from 29 sources, including Hitomi (search in Kotlin), nhentai, E-Hentai, Kemono, coomer, pawchive and
  cum.st; your own instance of any engine with **More → Sites → +**.
- Searches across several sites per tab, page by page, with a tag sidebar, post-filters, blacklists and favorites.
- Downloads in a foreground service that keeps going with the app closed, resumes after a restart, skips files already
  in the MD5 database and keeps per-site speed limits, with slower presets for sites that block fast clients.
- A folder per search (named after its first 5 tags) under the chosen download folder; filenames use the desktop
  tokens, listed in **Settings → Saving → Filename**.
- Pixiv and Mastodon sign-in on their own page (OAuth) with automatic token renewal, FurAffinity sign-in through its
  website form, and API-key pop-ups for sites that need one.
- Cloudflare and DDoS-Guard checks passed in a hidden in-app browser.
- Conversions: Pixiv ugoira → MP4, WebM → MP4, image format conversion, tags in image metadata and tag `.txt` files.
- Monitors that check saved searches on a timer, notify you and can download new images.
- Each batch download can be paused and resumed on its own (the button left of it, or its menu); a resumed batch
  goes on where it stopped instead of counting its files again.
- The "Now downloading" panel has one row per simultaneous download (it folds past 4; tap its header to show all),
  and finished files leave it right away even in a download folder with hundreds of files.
- Material 3 with dynamic colour and a themed icon.
