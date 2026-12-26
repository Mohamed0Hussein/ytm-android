<div align="center">
  <img src="docs/brand/aeri-ghost.png" alt="Aeri's ghost" width="96">
  <h1>Aeri for Android</h1>
  <p><strong>An unofficial Android port of <a href="https://github.com/grapedjuice/ytm-rs">Aeri</a>, the YouTube Music desktop app.</strong></p>
</div>

**Aeri for Android** is a YouTube Music player for Android: your home feed, search, albums,
artists and playlists, synced lyrics, background playback, Android Auto and offline downloads.
Its music engine is Aeri's own Rust code, running natively on the phone, and it takes Aeri's
name, ghost icon and themes.

> **Unofficial.** Aeri (formerly ytm-rs) is grapedjuice's desktop app. This port isn't made,
> endorsed or supported by Aeri's developer: report its problems here, not to Aeri.

## Features

- **Aeri's themes**: all of Aeri 0.5.0's presets (Aeri, Classic, Apple Music, Material 3, Burn,
  Spinning Record and the community's ports), with their marketplace pictures, in Library › 🎨.
  A theme sets the accent (fixed, the song's artwork, or Android's own), the page and Now
  Playing backgrounds, dim text, how round covers and thumbnails are, and how lyrics look.
  Animated backgrounds are simpler than on the desktop.
- **Home and search**: the home feed with its mood chips and paging; songs, albums, artists and playlists.
- **Album, playlist and artist pages**, and a queue that keeps going with the song's radio. The
  player's Queue tab shows what's next: tap to play, swipe away to remove, drag to move, or
  start a radio; shuffle and repeat sit beside the player's controls.
- **Synced lyrics** drawn like Aeri's (its port of Better Lyrics): a soft sweep and glow
  across each word, the letter wave, duet singers on either side, background vocals,
  instrumental breaks and smooth scrolling, all styled by the theme. Tap a line to jump to it;
  scroll by hand and it waits a few seconds before following the song again.
- **Background playback** with notification and lock-screen controls.
- **Pins**: mark favourite parts of a song in the player and jump straight to them, from the
  phone or Android Auto's "Next pin" button.
- **Android Auto**: browse Quick picks (songs, playlists and albums from your home feed),
  Liked songs, Downloads and History; search and voice ("play …"). The line being sung shows in
  the title. Hold the car's next/previous button to scrub.
  The player has Like, Start radio, Shuffle and Repeat buttons (the notification too), and
  its queue button lists the whole queue; tap a song there to play it.
- **Google sign-in** for your library, liked songs, history and likes.
- **Downloads** for offline play.
- **Played songs kept on the phone** (1–10 GB, least recently played first, in About › Storage):
  a song played again starts at once and plays offline, and the next song is loaded from
  halfway through the one playing.

## Install

Download the latest `aeri-android-<version>-build-<n>.apk` from
[Releases](https://github.com/Mohamed0Hussein/ytm-android/releases/latest) and open it on your
phone (arm64). Every push to `main` publishes a new release.

After that, Aeri updates itself: when a newer build is out it says so on Home (and in
Library › ⓘ), and **Update** downloads only the parts that changed (usually
under 1 MB of the 29 MB app) and installs it over the old one, keeping your
sign-in and downloads. It shows what's new since your build, the download's size and its speed. The first time, Android asks you to let Aeri install apps.

Say what a change does for people in [`WHATS_NEW.md`](WHATS_NEW.md): the lines a push adds there
are its release's notes, and what the app shows.

Every release is signed with the same key (the `YTM_KEYSTORE` and `YTM_KEYSTORE_PASSWORD`
secrets; main won't publish without them). Builds before that key were signed with a
throwaway key, so uninstall one of those once before installing a signed build. Builds
0.2.x were called "ytm" and update to Aeri in place; builds before 0.2.0 were called "ytm-rs"
and install as a separate app.

## Build

Needs Rust, the Android SDK + NDK (27), JDK 17, and `cargo install cargo-ndk`.
Expects Aeri (the `grapedjuice/ytm-rs` repository) checked out next to this folder (`../ytm-rs`),
at 0.5.0, commit `d3fdab8c9c035e435d59cfa459c09a79ec1e46cc`. The build copies its theme presets
and their pictures from `../ytm-rs/assets/themes`.

```sh
rustup target add aarch64-linux-android x86_64-linux-android i686-linux-android
cd core
# A short target dir: Windows' path limit breaks deep build folders.
CARGO_TARGET_DIR=/c/t/ytm cargo ndk -t arm64-v8a -t x86_64 -t x86 -P 26 -o ../app/src/main/jniLibs build --release
cd ..
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
```

`cargo run --example live` (in `core/`) checks search, streams, lyrics, home and a
download against the live service from the desktop. GitHub Actions
(`.github/workflows/build.yml`) does the same build for arm64 and publishes the release.

## How it's made

- `core/` is a Rust library made of Aeri's `ytm.rs`, `ytmapi.rs`, `innertube.rs`, `webmusic.rs`,
  `jsc.rs`, `lyrics.rs` and the rest of its model, **included by path from `../ytm-rs/src`**,
  unchanged. `src/shim/` replaces the desktop-only modules those files call (translations,
  OS keyring, proxy settings, disk cache, webview lyrics check). `src/api.rs` is the app's
  entry point: `call(method, json) -> json` over JNI.
- `app/` is Kotlin + Jetpack Compose. Media3 ExoPlayer plays the streams the core resolves
  (visionOS HLS signed out; the web player's 256 kbps stream with Premium), and a
  `MediaLibraryService` gives background playback, the notification, lock-screen controls and Android Auto.
- `vendor/rquickjs-sys` is rquickjs-sys 0.14.0 plus Android bindings (see its `ANDROID.md`).
- The icon is Aeri's ghost (`assets/icon/icon.png` in Aeri), on Aeri's dark background, with a
  silhouette of it for Android's themed icons and the notification. `docs/brand/` still holds
  the old ytm mark and banner, no longer used.

## Not done yet

- Lyrics sources that need Cloudflare's check (it runs in a desktop webview) are skipped.
- Signed-in sessions are stored as a file in the app's private storage, not Android Keystore.
- No proxy settings, Discord/Last.fm, Listen together, music videos or Chromecast.

## Credits and licence

Aeri for Android is an unofficial port of [Aeri](https://github.com/grapedjuice/ytm-rs) by
grapedjuice, whose code, name, icon and themes it uses, and like Aeri it is free software under
the [GNU GPL v3](LICENSE). The community themes are their creators', as credited in the app.
Neither Aeri nor this port is made by or affiliated with YouTube or Google.
