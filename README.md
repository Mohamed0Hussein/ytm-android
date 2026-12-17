# ytm-android

An Android app built on [ytm-rs](https://github.com/grapedjuice/ytm-rs)'s own code.
GPL-3.0, like ytm-rs.

- `core/` is a Rust library made of ytm-rs's `ytm.rs`, `ytmapi.rs`, `innertube.rs`, `webmusic.rs`,
  `jsc.rs`, `lyrics.rs` and the rest of its model, **included by path from `../ytm-rs/src`**,
  unchanged. `src/shim/` replaces the desktop-only modules those files call (translations,
  OS keyring, proxy settings, disk cache, webview lyrics check). `src/api.rs` is the app's
  entry point: `call(method, json) -> json` over JNI.
- `app/` is Kotlin + Jetpack Compose. Media3 ExoPlayer plays the streams the core resolves
  (visionOS HLS signed out; the web player's 256 kbps stream with Premium), and a
  `MediaSessionService` gives background playback, the notification and lock-screen controls.
- `vendor/rquickjs-sys` is rquickjs-sys 0.14.0 plus Android bindings (see its `ANDROID.md`).

## Features

Home feed (with paging), search (songs, albums, artists, playlists), album/playlist/artist
pages, a queue with auto radio, background playback, synced lyrics (word/line, tap a line
to seek), Google sign-in (library, liked songs, history, likes), and downloads for offline play.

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
download against the live service from the desktop.

## Not done yet

- Lyrics sources that need Cloudflare's check (it runs in a desktop webview) are skipped.
- Signed-in sessions are stored as a file in the app's private storage, not Android Keystore.
- No proxy settings, Discord/Last.fm, Listen together, music videos or Chromecast.
