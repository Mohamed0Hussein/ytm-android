# ytm branding — design

Approved in conversation on 2026-12-17.

## Intent

The app is a port of the desktop project ytm-rs and still wears its name ("ytm-rs"), Android's
stock play icon and a red close to YouTube's. The owner wants it to read as their own finished
product, everywhere: the app, its media (icon, artwork), the code and the repo.

## Decided by the owner

- **Name: `ytm`**, shown the way Gmail shows its name: one short word, lowercase, nothing else.
- Go ahead with the proposed design below.

## Goals

- One name, `ytm`, everywhere a person sees the app: launcher, recents, notification, lock
  screen, Android Auto, the home screen's header, the About screen, release files, README.
- An icon of its own: adaptive launcher icon, the monochrome layer Android 13+ uses for themed
  icons, a notification small icon, and the splash screen (Android 12+ shows the launcher icon).
- One accent colour, used the same way in the app, the icon and the repo's images.
- Code that carries the name: package/application id, theme, the JNI symbol that must match it.
- A repo that presents the product: README with a banner, description and topics, and a
  social preview image ready for the owner to upload.

## Non-goals

- Renaming the GitHub repo (`ytm-android` already fits).
- Store listing, translations, screenshots of the running app (no device or emulator here).
- Any change to features or behaviour beyond what the name and look touch.

## Anti-goals

- Looking like YouTube or Google: no play triangle, no YouTube red, no YouTube logo or wording
  in the mark. Saying in text that it plays YouTube Music is fine.
- Dropping the credit to ytm-rs or the GPL licence.

## Constraints

- Changing the application id makes Android see a new app: one uninstall of the old one.
  (Builds are already signed with different keys each run, so this costs nothing extra.)
- The Rust core's JNI entry point is named after the Kotlin package; both change together.
- Vector drawables only for the icon (no image tools in the build); PNG/SVG for the repo.

## Approaches

1. **Wordmark tile (chosen)** — lowercase "ytm" set in a rounded tile on the accent colour.
   Reads like Gmail's own-name identity; trivial to recognise; drawn as vector paths so it
   needs no font at runtime. Trade-off: three letters are small at notification size, so the
   small icon uses a simplified mark (below).
2. Abstract symbol (a wave or swing mark) — scales down better, but says nothing on its own and
   competes with every music app's wave.
3. Keep the stock icon, rename only — cheapest, but leaves the app without an identity, which
   is the point of the request.

## Design

- **Colour.** Accent violet `#7C5CFF` replaces `#FF4E45`. Backgrounds stay near-black
  (`#09090B` …). Pressed/secondary tints derive from the accent.
- **Mark.** "ytm" lowercase, heavy rounded geometric letters, white, centred in the adaptive
  icon's safe zone on a violet background. Monochrome layer: the same letters. Notification
  small icon: a white "y" glyph cut from the same letterforms (legible at 24 dp).
- **In the app.**
  - `android:label="ytm"`; Android Auto's root title "ytm".
  - Home screen header shows the "ytm" wordmark above the greeting.
  - About screen (from Library): wordmark, version, "Built on ytm-rs" with its link, the
    GPL-3.0 notice and the source link.
- **Code.**
  - Package and application id `io.github.mohamed0hussein.ytm`; sources move to
    `app/src/main/java/io/github/mohamed0hussein/ytm/`.
  - JNI symbol `Java_io_github_mohamed0hussein_ytm_Core_call`.
  - `YtmTheme` stays (it already says ytm); palette object keeps its name.
  - `versionName` 0.2.0; `versionCode` from the CI run number (1 locally).
- **Releases.** APK named `ytm-<versionName>-build-<n>.apk`; release title "ytm <version> (build n)".
- **Repo.** README rewritten around the product: banner (wordmark on dark), one-line pitch,
  features, install from Releases, build, credits. Repo description and topics set through the
  API. A 1280×640 social preview PNG committed under `docs/brand/` for the owner to upload.

## Left to the builder

- Exact letter paths of the wordmark and how the banner/preview images are produced.
- Where in Library the About entry sits.
