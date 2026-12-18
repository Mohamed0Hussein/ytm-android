# Android Auto Quick picks, and Import from Spotify — design

Approved in conversation on 2026-12-18.

## Android Auto Quick picks

Android Auto loads a browse folder whole and asks for no more as it scrolls, so "infinite"
suggestions there means a long list: the home feed's songs, then suggestions from the radios
of the first three (taken in turns so they mix), up to 100 songs, fetched fresh each time the
folder opens. Tapping one plays the rest of the list after it (as before).

## Import from Spotify

Reuse ytm-rs's transfer engine (`src/transfer/`, at the pinned commit) unchanged, included by
path like the rest of the core; the shim supplies what it takes from the desktop app (a
`Backend` with the API and runtime, the like helpers copied from `backend.rs`, English text for
its messages, `login::forget`, `proxy::apply`). The core exposes the transfer as calls the app
polls (`transferState`, `spotifySignIn/Out`, `spotifyLookUp`, `transferStart/Decide/
FinishReview/Pause/Cancel/Dismiss`).

Library → Import from Spotify:
1. YouTube Music sign-in required (the songs go into the account).
2. A pasted playlist link, or Spotify sign-in (WebView, `sp_dc` cookie) for Liked Songs and the
   library; a saved, unfinished transfer can be resumed.
3. "Like the songs instead" switch; off = a new private playlist named after the source.
4. Progress (reading, searching with ETA, saving), pause and cancel.
5. Review: each doubtful song with its match and alternatives — keep, pick another, skip, or
   keep the rest as matched.
6. Done: counts, and the new playlist(s) to open.

Non-goals for now: keeping playlists in sync with Spotify (needs a background job).
