//! ytm-rs's shared code (YouTube Music API, stream URLs, lyrics), built for Android.
//! The modules are ytm-rs's own files, included by path so upstream fixes come along;
//! `shim` stands in for the desktop-only modules they call.

#![allow(dead_code, unused_imports)]

mod shim;
pub(crate) use shim::{backend, cache, deeplink, i18n, login, proxy, themes_site, turnstile, vault};

macro_rules! tr {
    ($id:literal) => { $crate::i18n::text($id) };
    ($id:literal, $($name:ident = $value:expr),+ $(,)?) => {
        $crate::i18n::format($id, &[$((stringify!($name), $crate::i18n::arg($value))),+])
    };
}
pub(crate) use tr;

pub fn unix_ms() -> u64 {
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64)
}
pub fn unix_secs() -> u64 { unix_ms() / 1000 }

#[path = "../../../ytm-rs/src/ytm.rs"] pub(crate) mod ytm;
#[path = "../../../ytm-rs/src/ytmapi.rs"] pub(crate) mod ytmapi;
#[path = "../../../ytm-rs/src/innertube.rs"] pub(crate) mod innertube;
#[path = "../../../ytm-rs/src/webmusic.rs"] pub(crate) mod webmusic;
#[path = "../../../ytm-rs/src/jsc.rs"] pub(crate) mod jsc;
#[path = "../../../ytm-rs/src/model.rs"] pub(crate) mod model;
#[path = "../../../ytm-rs/src/link.rs"] pub(crate) mod link;
#[path = "../../../ytm-rs/src/elsewhere.rs"] pub(crate) mod elsewhere;
#[path = "../../../ytm-rs/src/locale.rs"] pub(crate) mod locale;
#[path = "../../../ytm-rs/src/quality.rs"] pub(crate) mod quality;
#[path = "../../../ytm-rs/src/lyrics.rs"] pub(crate) mod lyrics;
#[path = "../../../ytm-rs/src/lyrics_cache.rs"] pub(crate) mod lyrics_cache;
#[path = "../../../ytm-rs/src/transfer/mod.rs"] pub(crate) mod transfer;

pub mod api;
pub use api::call;
