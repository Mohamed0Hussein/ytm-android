//! What the Android app calls: one entry point, `call(method, args)`, JSON in and out.
//! Each call blocks its (background) thread until the answer is ready; Kotlin calls
//! from `Dispatchers.IO`.

use std::path::{Path, PathBuf};
use std::sync::{Arc, OnceLock};

use anyhow::{Context, anyhow, bail};
use serde_json::{Value, json};

use crate::backend::{ArtistPage, Backend, Collection};
use crate::innertube::{self, Want};
use crate::jsc::Solver;
use crate::model::Track;
use crate::transfer::spotify::Source;
use crate::transfer::{Account, Decision, Dest, Phase, Search, Transfer};
use crate::webmusic::{self, Session};
use crate::ytm::{self, Filter};
use crate::ytmapi::Api;
use crate::{lyrics, proxy};

struct Core {
    data_dir: PathBuf,
    rt: tokio::runtime::Runtime,
    api: Arc<Api>,
    /// ytm-rs's Spotify transfer, run on `rt` (see `transfer_state`).
    transfer: Arc<Transfer>,
    solver: Solver,
    lyrics: lyrics::Client,
}

static CORE: OnceLock<Core> = OnceLock::new();

fn core() -> anyhow::Result<&'static Core> {
    CORE.get().ok_or_else(|| anyhow!("init wasn't called"))
}

pub fn init(data_dir: &Path) -> anyhow::Result<()> {
    if CORE.get().is_some() {
        return Ok(());
    }
    std::fs::create_dir_all(data_dir)?;
    let rt = tokio::runtime::Builder::new_multi_thread().worker_threads(4).enable_all().build()?;
    // lyrics::Client sweeps its cache on a tokio task: build it inside the runtime.
    let lyrics = rt.block_on(async { lyrics::Client::new(proxy::http(), data_dir) });
    let transfer = Transfer::new(data_dir, Arc::new(|| {}));
    let api = Arc::new(Api::new(data_dir));
    keep_signed_in(&rt, api.clone());
    let _ = CORE.set(Core { data_dir: data_dir.to_owned(), rt, api, transfer, solver: Solver::new(data_dir), lyrics });
    Ok(())
}

/// Refresh the session's cookies now and every ten minutes while the app runs, as an
/// open YouTube tab does (and as ytm-rs's backend does): Google signs out a copy that
/// stops taking new ones. Only signing out here ends the session; a refused refresh is
/// logged and tried again.
fn keep_signed_in(rt: &tokio::runtime::Runtime, api: Arc<Api>) {
    const EVERY: std::time::Duration = std::time::Duration::from_secs(10 * 60);
    rt.spawn(async move {
        loop {
            if api.account().is_some() {
                api.ensure_visitor().await;
                match api.rotate().await {
                    Ok(()) => log::debug!("session cookies refreshed"),
                    Err(e) => log::info!("refreshing session cookies failed: {e:#}"),
                }
            }
            tokio::time::sleep(EVERY).await;
        }
    });
}

/// Run `method` with `args` (a JSON object); the answer as JSON, or `{"error": "..."}`.
pub fn call(method: &str, args: &str) -> String {
    let out = (|| {
        let args: Value = if args.is_empty() { json!({}) } else { serde_json::from_str(args)? };
        if method == "init" {
            init(Path::new(str_arg(&args, "dataDir")?))?;
            return Ok(json!(true));
        }
        let c = core()?;
        c.rt.block_on(dispatch(c, method, &args))
    })();
    match out {
        Ok(v) => v.to_string(),
        Err(e) => {
            log::warn!("{method}: {e:#}");
            json!({ "error": format!("{e:#}") }).to_string()
        }
    }
}

fn str_arg<'a>(args: &'a Value, key: &str) -> anyhow::Result<&'a str> {
    args[key].as_str().ok_or_else(|| anyhow!("missing argument {key}"))
}

async fn dispatch(c: &Core, method: &str, a: &Value) -> anyhow::Result<Value> {
    let api = &c.api;
    let auth = api.account().is_some();
    Ok(match method {
        "home" => {
            let p = ytm::home(api, a["params"].as_str(), auth, false).await?;
            json!({ "chips": p.chips, "shelves": p.shelves, "continuation": p.continuation })
        }
        "homeMore" => {
            let p = ytm::home_more(api, str_arg(a, "token")?, auth, false).await?;
            json!({ "shelves": p.shelves, "continuation": p.continuation })
        }
        "search" => {
            let q = str_arg(a, "q")?;
            let (songs, albums, artists, playlists) = tokio::join!(
                ytm::search_songs_page(api, q, auth),
                ytm::search_cards(api, q, Filter::Albums, auth),
                ytm::search_cards(api, q, Filter::Artists, auth),
                ytm::search_cards(api, q, Filter::Playlists, auth),
            );
            let songs = songs?;
            json!({
                "tracks": songs.tracks, "continuation": songs.continuation,
                "albums": albums.unwrap_or_default(), "artists": artists.unwrap_or_default(),
                "playlists": playlists.unwrap_or_default(),
            })
        }
        "searchMore" => {
            let p = ytm::search_more(api, str_arg(a, "token")?, auth).await?;
            json!({ "tracks": p.tracks, "continuation": p.continuation })
        }
        "album" => collection(ytm::album(api, str_arg(a, "id")?).await?),
        "playlist" => collection(ytm::playlist(api, str_arg(a, "id")?, auth, None).await?),
        "artist" => artist(ytm::artist(api, str_arg(a, "id")?, auth).await?),
        "radio" => json!(ytm::radio(api, str_arg(a, "videoId")?, a["mix"].as_str(), auth, 50).await?),
        "stream" => stream(c, str_arg(a, "videoId")?, Want::Play).await?,
        "lyrics" => lyrics_for(c, &serde_json::from_value(a["track"].clone())?).await?,
        "download" => download(c, str_arg(a, "videoId")?, Path::new(str_arg(a, "dir")?)).await?,

        // Account.
        "signIn" => {
            let s = Session::new(str_arg(a, "cookie")?.to_owned(), a["sessionIndex"].as_u64().unwrap_or(0) as u32, None);
            anyhow::ensure!(s.has_auth_cookie(), "those cookies aren't a signed-in Google session");
            api.sign_in(s);
            let (name, photo) = ytm::account(api).await.unwrap_or_default();
            json!({ "name": name, "photo": photo })
        }
        "signOut" => {
            api.sign_out();
            json!(true)
        }
        "account" => match auth {
            true => {
                let (name, photo) = ytm::account(api).await?;
                json!({ "signedIn": true, "name": name, "photo": photo })
            }
            false => json!({ "signedIn": false }),
        },
        "library" => {
            let (pl, al, ar) = tokio::join!(ytm::saved_playlists(api), ytm::saved_albums(api), ytm::subscribed_artists(api));
            json!({ "playlists": pl?, "albums": al.unwrap_or_default(), "artists": ar.unwrap_or_default() })
        }
        "history" => json!(ytm::history(api).await?),
        "liked" => collection(ytm::playlist(api, "LM", true, None).await?),
        "setLike" => {
            ytm::set_like(api, str_arg(a, "videoId")?, a["like"].as_bool().unwrap_or(true)).await?;
            json!(true)
        }
        "rating" => json!(ytm::song_rating(api, str_arg(a, "videoId")?).await?.map(|r| format!("{r:?}"))),

        // Import from Spotify (ytm-rs's transfer). The app polls `transferState`.
        "transferState" => transfer_state(c),
        "spotifySignIn" => {
            c.transfer.set_cookie(Some(str_arg(a, "cookie")?.to_owned()), &backend(c));
            transfer_state(c)
        }
        "spotifySignOut" => {
            c.transfer.set_cookie(None, &backend(c));
            transfer_state(c)
        }
        "spotifyLookUp" => {
            c.transfer.look_up(&backend(c), str_arg(a, "link")?);
            transfer_state(c)
        }
        "transferStart" => {
            let source = match str_arg(a, "source")? {
                "liked" => Source::Liked,
                id => Source::Playlist(id.to_owned()),
            };
            let dest = match a["toLiked"].as_bool().unwrap_or(false) {
                true => Dest::Liked,
                false => Dest::Playlist(str_arg(a, "name")?.to_owned()),
            };
            c.transfer.start(&backend(c), source, dest, a["resume"].as_bool().unwrap_or(false), false);
            transfer_state(c)
        }
        "transferDecide" => {
            let doubt = a["doubt"].as_u64().context("missing argument doubt")? as usize;
            let decision = match str_arg(a, "decision")? {
                "keep" => Decision::Keep,
                "skip" => Decision::Skip,
                _ => Decision::Pick(a["pick"].as_u64().context("missing argument pick")? as usize),
            };
            c.transfer.decide(doubt, decision);
            transfer_state(c)
        }
        "transferFinishReview" => {
            c.transfer.finish_review();
            transfer_state(c)
        }
        "transferPause" => {
            c.transfer.set_paused(a["paused"].as_bool().unwrap_or(true));
            transfer_state(c)
        }
        "transferCancel" => {
            c.transfer.cancel();
            transfer_state(c)
        }
        "transferDismiss" => {
            c.transfer.dismiss();
            transfer_state(c)
        }
        m => bail!("unknown method {m}"),
    })
}

fn backend(c: &Core) -> Backend {
    Backend::new(c.api.clone(), c.rt.handle().clone())
}

fn entry(e: &crate::transfer::spotify::Entry) -> Value {
    json!({ "key": e.source.key(), "name": e.name, "owner": e.owner, "count": e.count, "art": e.art })
}

/// Everything the import screen shows: the Spotify account, a pasted link's lookup, a
/// transfer that can be resumed, and the running (or finished) transfer.
fn transfer_state(c: &Core) -> Value {
    let t = &c.transfer;
    t.ensure_account(&backend(c));
    let account = match &*t.account.lock().unwrap() {
        Account::SignedOut => json!({ "state": "signedOut" }),
        Account::Unknown | Account::Loading => json!({ "state": "loading" }),
        Account::Failed(e) => json!({ "state": "failed", "error": e }),
        Account::SignedIn { name, library } => json!({ "state": "signedIn", "name": name, "library": library.iter().map(entry).collect::<Vec<_>>() }),
    };
    let lookup = t.lookup.lock().unwrap().as_ref().map(|(link, found)| match found {
        None => json!({ "link": link, "loading": true }),
        Some(Ok(e)) => json!({ "link": link, "entry": entry(e) }),
        Some(Err(e)) => json!({ "link": link, "error": e }),
    });
    let resumable = t.resumable.lock().unwrap().as_ref().map(|r| json!({
        "key": r.source.key(), "name": r.name, "toLiked": r.dest == Dest::Liked, "searched": r.searched, "total": r.total,
    }));
    let job = t.job.lock().unwrap().as_ref().map(|j| {
        let (phase, error) = match &j.phase {
            Phase::Reading => ("reading", None),
            Phase::Searching => ("searching", None),
            Phase::Checking => ("checking", None),
            Phase::Review => ("review", None),
            Phase::Saving => ("saving", None),
            Phase::Done => ("done", None),
            Phase::Failed(e) => ("failed", Some(e.clone())),
        };
        let doubt = j.current_doubt().and_then(|k| {
            let d = &j.doubts[k];
            let song = j.tracks.get(d.index)?;
            Some(json!({
                "doubt": k, "song": song, "match": j.results.get(d.index).and_then(Search::track),
                "candidates": d.candidates, "videos": d.videos, "loading": d.loading,
            }))
        });
        json!({
            "name": j.name, "toLiked": j.dest == Dest::Liked, "phase": phase, "error": error,
            "paused": j.paused, "waiting": j.waiting, "read": [j.read.0, j.read.1],
            "searched": j.searched(), "total": j.results.len(), "eta": j.eta(),
            "found": j.count(|r| matches!(r, Search::Found(_))),
            "unsure": j.count(|r| matches!(r, Search::Unsure(_))),
            "missing": j.count(|r| matches!(r, Search::Missing)),
            "notSongs": j.not_songs, "saving": [j.saving.0, j.saving.1],
            "doubts": j.doubts.len(), "decided": j.doubts.iter().filter(|d| d.decision.is_some()).count(),
            "doubt": doubt,
            "summary": j.summary.as_ref().map(|s| json!({
                "added": s.added, "duplicates": s.duplicates, "already": s.already, "playlists": s.playlists,
            })),
        })
    });
    json!({ "account": account, "lookup": lookup, "resumable": resumable, "job": job, "youtubeSignedIn": c.api.account().is_some() })
}

fn collection(c: Collection) -> Value {
    json!({
        "id": c.id, "isAlbum": c.is_album, "title": c.title, "subtitle": c.subtitle,
        "artists": c.artists, "description": c.description, "thumbs": c.thumbs,
        "tracks": c.tracks, "mix": c.mix, "count": c.count,
    })
}

fn artist(p: ArtistPage) -> Value {
    let releases: Vec<Value> = p.releases.into_iter().map(|r| json!({ "title": r.title, "cards": r.cards })).collect();
    json!({
        "id": p.id, "name": p.name, "banner": p.banner, "subscribers": p.subscribers,
        "description": p.description, "top": p.top, "mix": p.mix, "releases": releases,
        "videos": p.videos, "playlists": p.playlists, "similar": p.similar,
    })
}

/// Where a song plays from, for ExoPlayer: a file URL, or an HLS media playlist written
/// out here (ExoPlayer plays it from disk; its segments are absolute googlevideo URLs).
async fn stream(c: &Core, video_id: &str, want: Want) -> anyhow::Result<Value> {
    let http = proxy::http();
    let file = |s: innertube::Stream, ua: &str| {
        json!({ "kind": "file", "url": s.url, "userAgent": ua, "durationMs": s.duration_ms, "size": s.size, "opus": s.opus, "loudnessDb": s.loudness_db })
    };
    let mut errors = Vec::new();

    // 1. Premium accounts: the signed-in web player's 256 kbps stream, once the solver is set up.
    let account = c.api.account();
    if let Some(s) = &account
        && s.is_premium(&http).await.unwrap_or(false)
    {
        match s.audio_stream(&http, &c.solver, video_id, want).await {
            Ok(webmusic::Audio::YouTube(st)) => return Ok(file(st, webmusic::UA)),
            Ok(webmusic::Audio::Feed(f)) => return Ok(json!({ "kind": "file", "url": f.url, "userAgent": webmusic::UA, "durationMs": f.duration_ms })),
            Err(e) => errors.push(format!("web: {e:#}")),
        }
    }

    // 2. visionOS HLS, the usual signed-out path (its file URLs stop at 1 MiB without a PO token).
    if want == Want::Play {
        for fresh in [false, true] {
            let vd = c.api.visitor_data(fresh).await?;
            match innertube::hls_audio(&http, video_id, &vd).await {
                Ok(h) => {
                    let path = c.data_dir.join("hls").join(format!("{video_id}.m3u8"));
                    crate::cache::write_atomic(&path, m3u8(&h.segments, h.duration_ms).as_bytes())?;
                    return Ok(json!({ "kind": "hls", "path": path, "userAgent": innertube::UA, "durationMs": h.duration_ms, "loudnessDb": h.loudness_db }));
                }
                Err(e) => errors.push(format!("hls: {e:#}")),
            }
        }
    }

    // 3. visionOS file, 4. iOS Producer (Made for Kids songs).
    let vd = c.api.visitor_data(false).await?;
    match innertube::audio_stream(&http, video_id, &vd, want).await {
        Ok(s) => return Ok(file(s, innertube::UA)),
        Err(e) => errors.push(format!("visionOS: {e:#}")),
    }
    match innertube::ios_producer_audio_stream(&http, video_id, &vd).await {
        Ok(s) => return Ok(file(s, innertube::IOS_PRODUCER_UA)),
        Err(e) => errors.push(format!("iOS Producer: {e:#}")),
    }

    // 5. Signed in without Premium: the web player still plays age-restricted songs.
    if let Some(s) = &account {
        match s.audio_stream(&http, &c.solver, video_id, want).await {
            Ok(webmusic::Audio::YouTube(st)) => return Ok(file(st, webmusic::UA)),
            Ok(webmusic::Audio::Feed(f)) => return Ok(json!({ "kind": "file", "url": f.url, "userAgent": webmusic::UA, "durationMs": f.duration_ms })),
            Err(e) => errors.push(format!("web: {e:#}")),
        }
    }
    bail!("no stream for {video_id}: {}", errors.join("; "))
}

/// An HLS media playlist for segments given by their start times (s).
pub fn m3u8(segments: &[(f64, String)], duration_ms: u64) -> String {
    let total = duration_ms as f64 / 1000.0;
    let durs: Vec<f64> = segments.iter().enumerate().map(|(i, (start, _))| {
        let end = segments.get(i + 1).map_or(total.max(*start), |n| n.0);
        (end - start).max(0.001)
    }).collect();
    let target = durs.iter().cloned().fold(1.0, f64::max).ceil() as u64;
    let mut s = format!("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:{target}\n#EXT-X-MEDIA-SEQUENCE:0\n#EXT-X-PLAYLIST-TYPE:VOD\n");
    for ((_, url), d) in segments.iter().zip(durs) {
        s.push_str(&format!("#EXTINF:{d:.3},\n{url}\n"));
    }
    s.push_str("#EXT-X-ENDLIST\n");
    s
}

/// The best lyrics found: time-synced first (word-timed over line-timed), plain last.
async fn lyrics_for(c: &Core, t: &Track) -> anyhow::Result<Value> {
    let artist = t.artist_line();
    let (bare_song, main_artist) = ytm::lyrics_names(t);
    let q = lyrics::Query {
        video_id: &t.id,
        song: &t.title,
        artist: &artist,
        album: t.album.as_ref().map(|a| a.name.as_str()),
        duration: t.duration,
        bare_song: &bare_song,
        main_artist: &main_artist,
    };
    let set = c.lyrics.fetch(&q, ytm::lyrics(&c.api, &t.id)).await?;
    let best = set.sources.into_iter().filter(lyrics::usable).max_by_key(|l| l.sync);
    Ok(json!(best))
}

/// Save a song for offline play. Premium: the web player's AAC file (.m4a), in ranges.
/// Otherwise the visionOS HLS segments (its file URLs refuse whole downloads without a
/// PO token), each one's ID3 header dropped, as one ADTS AAC stream (.aac).
async fn download(c: &Core, video_id: &str, dir: &Path) -> anyhow::Result<Value> {
    let http = proxy::http();
    std::fs::create_dir_all(dir)?;
    let mut parts: Vec<(String, Option<(u64, u64)>)> = Vec::new();
    let (ua, ext) = 'found: {
        if let Some(s) = c.api.account()
            && s.is_premium(&http).await.unwrap_or(false)
            && let Ok(webmusic::Audio::YouTube(st)) = s.audio_stream(&http, &c.solver, video_id, Want::Aac).await
        {
            const CHUNK: u64 = 1 << 20;
            parts = (0..st.size).step_by(CHUNK as usize).map(|at| (st.url.clone(), Some((at, (at + CHUNK).min(st.size) - 1)))).collect();
            break 'found (webmusic::UA, "m4a");
        }
        let vd = c.api.visitor_data(false).await?;
        let h = innertube::hls_audio(&http, video_id, &vd).await?;
        parts = h.segments.into_iter().map(|(_, u)| (u, None)).collect();
        (innertube::UA, "aac")
    };
    let path = dir.join(format!("{video_id}.{ext}"));
    let tmp = path.with_extension("part");
    let mut out = tokio::fs::File::create(&tmp).await?;
    let mut size = 0u64;
    for (url, range) in &parts {
        let mut tries = 0;
        let bytes = loop {
            let mut req = http.get(url).header("User-Agent", ua);
            if let Some((a, b)) = range {
                req = req.header("Range", format!("bytes={a}-{b}"));
            }
            let got = async { anyhow::Ok(req.send().await?.error_for_status()?.bytes().await?) }.await;
            match got {
                Ok(b) => break b,
                Err(e) if tries < 4 => log::info!("download {video_id}: {e:#}"),
                Err(e) => return Err(e).context("download"),
            }
            tries += 1;
            tokio::time::sleep(std::time::Duration::from_millis(500 << tries)).await;
        };
        let body = if range.is_none() { strip_id3(&bytes) } else { &bytes[..] };
        tokio::io::AsyncWriteExt::write_all(&mut out, body).await?;
        size += body.len() as u64;
    }
    tokio::io::AsyncWriteExt::flush(&mut out).await?;
    drop(out);
    std::fs::rename(&tmp, &path)?;
    Ok(json!({ "path": path, "size": size }))
}

/// An HLS packed-audio segment without its leading ID3v2 tag (the segment's timestamp).
pub fn strip_id3(b: &[u8]) -> &[u8] {
    if b.len() >= 10 && &b[..3] == b"ID3" {
        let size = b[6..10].iter().fold(0usize, |n, &x| (n << 7) | (x & 0x7f) as usize);
        let footer = if b[5] & 0x10 != 0 { 10 } else { 0 };
        return &b[(10 + size + footer).min(b.len())..];
    }
    b
}

// JNI: io.github.mohamed0hussein.ytm.Core.call(String, String): String
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_mohamed0hussein_ytm_Core_call<'l>(
    mut env: jni::JNIEnv<'l>,
    _class: jni::objects::JClass<'l>,
    method: jni::objects::JString<'l>,
    args: jni::objects::JString<'l>,
) -> jni::sys::jstring {
    static LOG: std::sync::Once = std::sync::Once::new();
    LOG.call_once(|| android_logger::init_once(android_logger::Config::default().with_tag("ytm-core").with_max_level(log::LevelFilter::Info)));
    let method: String = env.get_string(&method).map(Into::into).unwrap_or_default();
    let args: String = env.get_string(&args).map(Into::into).unwrap_or_default();
    // A panic in a parser must fail this call, not the app.
    let out = std::panic::catch_unwind(|| call(&method, &args))
        .unwrap_or_else(|_| json!({ "error": format!("{method} panicked") }).to_string());
    env.new_string(out).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}
