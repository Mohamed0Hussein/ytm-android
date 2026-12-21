<p align="center"><img src="docs/brand/banner.png" alt="ytm" width="100%"></p>

**ytm** is a YouTube Music player for Android: your home feed, search, albums, artists and
playlists, synced lyrics, background playback, Android Auto and offline downloads, in a fast
dark interface. Its music engine is [ytm-rs](https://github.com/grapedjuice/ytm-rs)'s Rust code,
running natively on the phone.

## Features

- **Home and search**: the home feed with its mood chips and paging; songs, albums, artists and playlists.
- **Album, playlist and artist pages**, and a queue that keeps going with the song's radio. The
  player's Queue tab shows what's next: tap to play, swipe away to remove, drag to move, or
  start a radio; shuffle and repeat sit beside the player's controls.
- **Synced lyrics**, word by word or line by line. Tap a line to jump to it.
- **Background playback** with notification and lock-screen controls.
- **Android Auto**: browse Quick picks, Liked songs, Downloads and History; search and voice
  ("play …"); lyrics follow along in the title line. Hold the car's next/previous button to scrub.
  The player has Like, Start radio, Shuffle and Repeat buttons (the notification too), and
  its queue button lists the whole queue; tap a song there to play it.
- **Google sign-in** for your library, liked songs, history and likes.
- **Downloads** for offline play.
- **Played songs kept on the phone** (1–10 GB, least recently played first, in About › Storage):
  a song played again starts at once and plays offline, and the next song is loaded from
  halfway through the one playing.

## Install

Download the latest `ytm-<version>-build-<n>.apk` from
[Releases](https://github.com/Mohamed0Hussein/ytm-android/releases/latest) and open it on your
phone (arm64). Every push to `main` publishes a new release.

After that, ytm updates itself: when a newer build is out it says so on Home (and in
Library › ⓘ), and **Update** downloads it and installs it over the old one, keeping your
sign-in and downloads. The first time, Android asks you to let ytm install apps.

Every release is signed with the same key (the `YTM_KEYSTORE` and `YTM_KEYSTORE_PASSWORD`
secrets; main won't publish without them). Builds before that key were signed with a
throwaway key, so uninstall one of those once before installing a signed build. Builds
before 0.2.0 were called "ytm-rs" and install as a separate app.

## Build

Needs Rust, the Android SDK + NDK (27), JDK 17, and `cargo install cargo-ndk`.
Expects ytm-rs checked out next to this folder (`../ytm-rs`), tested at commit `e7ccea1a48cab076272944c3f7ec4c24a2244f0d`.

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

- `core/` is a Rust library made of ytm-rs's `ytm.rs`, `ytmapi.rs`, `innertube.rs`, `webmusic.rs`,
  `jsc.rs`, `lyrics.rs` and the rest of its model, **included by path from `../ytm-rs/src`**,
  unchanged. `src/shim/` replaces the desktop-only modules those files call (translations,
  OS keyring, proxy settings, disk cache, webview lyrics check). `src/api.rs` is the app's
  entry point: `call(method, json) -> json` over JNI.
- `app/` is Kotlin + Jetpack Compose. Media3 ExoPlayer plays the streams the core resolves
  (visionOS HLS signed out; the web player's 256 kbps stream with Premium), and a
  `MediaLibraryService` gives background playback, the notification, lock-screen controls and Android Auto.
- `vendor/rquickjs-sys` is rquickjs-sys 0.14.0 plus Android bindings (see its `ANDROID.md`).
- `docs/brand/` holds the mark (`mark.svg`), the banner and the social preview; the app's icons
  are the same paths as vector drawables.

## Not done yet

- Lyrics sources that need Cloudflare's check (it runs in a desktop webview) are skipped.
- Signed-in sessions are stored as a file in the app's private storage, not Android Keystore.
- No proxy settings, Discord/Last.fm, Listen together, music videos or Chromecast.

## Credits and licence

ytm is built on [ytm-rs](https://github.com/grapedjuice/ytm-rs) and, like it, is free software
under the [GNU GPL v3](LICENSE). ytm isn't made by or affiliated with YouTube or Google.
