# ytm Branding Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Rebrand the app, its media, code and repo as `ytm`.

**Architecture:** One set of letter paths (stroked centre-lines, round caps) is the source of the
mark: the same path data goes into Android vector drawables and the repo's SVGs. Kotlin package
moves to `io.github.mohamed0hussein.ytm`; the Rust JNI symbol follows it.

**Tech Stack:** Android vector drawables / adaptive icons, Jetpack Compose, Rust (JNI), GitHub Actions, SVG rendered to PNG with headless Chromium.

**Spec:** `docs/superpowers/specs/2026-12-17-ytm-branding-design.md`

## Global Constraints

- Name `ytm`, lowercase, everywhere a person sees it.
- Accent `#7C5CFF`; background `#09090B`. No YouTube red, play triangle or YouTube logo in the mark.
- Package / application id `io.github.mohamed0hussein.ytm`; JNI symbol `Java_io_github_mohamed0hussein_ytm_Core_call`.
- `versionName` 0.2.0; `versionCode` = `GITHUB_RUN_NUMBER` in CI, 1 locally.
- Credit to ytm-rs and the GPL-3.0 notice stay (README and About screen).

## Review Focus

- The mark inside the adaptive icon's 66 dp safe circle under any launcher mask (circle, squircle) — check by rendering with a circular mask.
- Themed icons (Android 13+) — monochrome layer present and identical in shape.
- Notification small icon legible at 24 dp — render at 24 px and look.
- JNI symbol matching the new package — a mismatch only fails at runtime (`UnsatisfiedLinkError` on first `Core.call`); check by grepping both names against each other.
- Splash/window background on Android 8–11 (no splash API) — dark, not white flash.

There is no unit-test suite in this repo; each task is verified by rendering (images) or by the CI build (code), as its steps say.

---

### Task 1: The mark

**Files:**
- Create: `docs/brand/mark.svg`, `docs/brand/render.js` (Chromium SVG→PNG), `docs/brand/icon-preview.png`
- Create: `app/src/main/res/drawable/ic_launcher_foreground.xml`, `drawable/ic_launcher_monochrome.xml`, `drawable/media3_notification_small_icon.xml`, `drawable/wordmark.xml`, `values/colors.xml`, `mipmap-anydpi-v26/ic_launcher.xml`

**Interfaces:** Produces drawables `R.drawable.wordmark` (white, tintable), `R.mipmap.ic_launcher`, colour `R.color.ytm_accent`.

- [ ] Draw "ytm" as stroked paths in `mark.svg`; render the launcher icon at 432 px with a circular mask and the "y" small icon at 24 px; look at both.
- [ ] Port the same path data into the vector drawables (108×108 viewport, scaled group inside the safe zone). The small icon overrides Media3's `media3_notification_small_icon`.
- [ ] Commit.

### Task 2: App name, theme, splash, accent

**Files:** Modify `AndroidManifest.xml`, `Theme.kt`, `Screens.kt`, `PlaybackService.kt`; create `res/values/themes.xml`, `res/values-v31/themes.xml`.

- [ ] `android:label="ytm"`, `android:icon="@mipmap/ic_launcher"`, theme `@style/Theme.Ytm` (dark window background; v31 sets `windowSplashScreenBackground` to `#09090B`).
- [ ] `Ink.accent = 0xFF7C5CFF`; red tints in Home fallback (`0xFF3A1414`) and the Library sign-in card (`0xFF5B1515`) move to violet shades.
- [ ] Android Auto root title "ytm"; Home header shows `R.drawable.wordmark` above the greeting.
- [ ] Commit.

### Task 3: About screen

**Files:** Modify `MainActivity.kt` (`Screen.About`), `Screens.kt` (`AboutScreen`, entry in Library), `app/build.gradle.kts` (`buildConfig = true`).

- [ ] `AboutScreen(nav: Nav, modifier: Modifier)`: wordmark, "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", "Built on ytm-rs" (opens https://github.com/grapedjuice/ytm-rs), "Free software under the GNU GPL v3", source link https://github.com/Mohamed0Hussein/ytm-android.
- [ ] Library gets an info button in its header that opens it.
- [ ] Commit.

### Task 4: Package rename and versioning

**Files:** Move `app/src/main/java/dev/ytmrs/android/*` → `app/src/main/java/io/github/mohamed0hussein/ytm/`; modify `app/build.gradle.kts`, `core/src/api.rs`.

- [ ] `git mv`, rewrite `package` lines; namespace + applicationId; JNI symbol and its comment.
- [ ] `versionName = "0.2.0"`, `versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1`.
- [ ] Verify: `grep -rn ytmrs app core/src` prints nothing; JNI name matches package.
- [ ] Commit.

### Task 5: Releases and repo

**Files:** Modify `.github/workflows/build.yml`, `README.md`; create `docs/brand/banner.svg`, `docs/brand/banner.png`, `docs/brand/social-preview.png`.

- [ ] Workflow: APK named `ytm-<versionName>-build-<n>.apk`, release title `ytm <versionName> (build <n>)`.
- [ ] README: banner, pitch, features, install from Releases, build, credits/licence.
- [ ] Set repo description and topics via `gh api -X PATCH repos/Mohamed0Hussein/ytm-android` and `.../topics`.
- [ ] Commit, push branch; the CI build is the compile check; its pre-release is the install to test.
