//! Stand-ins for the desktop app's modules that the shared code reaches into:
//! translations, the OS keyring, the proxy settings, the disk cache and the
//! webview-based lyrics check. Each keeps the upstream signature.

pub mod backend;

pub mod i18n {
    /// No Fluent bundle on Android: messages surface as their ids (only errors use them).
    pub fn text(id: &'static str) -> &'static str { id }
    pub fn format(id: &'static str, args: &[(&'static str, String)]) -> String {
        let mut s = id.to_owned();
        for (k, v) in args { s.push_str(&format!(" {k}={v}")); }
        s
    }
    pub fn arg<T: ToString>(v: T) -> String { v.to_string() }
    pub fn decimal(n: &str) -> String { n.to_owned() }
    pub fn content_language_name(code: &str) -> String { code.to_owned() }
}

/// Secrets as files in the app's private data dir (sandboxed per app on Android).
/// ponytail: plain files; wrap with Android Keystore if the threat model needs it.
pub mod vault {
    use std::path::Path;
    fn file(name: &str, dir: &Path) -> std::path::PathBuf { dir.join(format!("{name}.secret")) }
    pub fn get(name: &str, data_dir: &Path) -> Option<Vec<u8>> { std::fs::read(file(name, data_dir)).ok() }
    pub fn set(name: &str, data_dir: &Path, secret: &[u8]) -> anyhow::Result<()> {
        std::fs::create_dir_all(data_dir)?;
        Ok(crate::shim::cache::write_atomic(&file(name, data_dir), secret)?)
    }
    pub fn delete(name: &str, data_dir: &Path) { let _ = std::fs::remove_file(file(name, data_dir)); }
}

pub mod cache {
    use std::path::Path;
    use std::time::SystemTime;
    pub fn write_atomic(path: &Path, bytes: &[u8]) -> std::io::Result<()> {
        if let Some(d) = path.parent() { std::fs::create_dir_all(d)?; }
        let tmp = path.with_extension("tmp");
        std::fs::write(&tmp, bytes)?;
        std::fs::rename(tmp, path)
    }
    pub fn touch(path: &Path) {
        if let Ok(f) = std::fs::File::options().write(true).open(path) { let _ = f.set_modified(SystemTime::now()); }
    }
    /// Drop the oldest `ext` files in `dir` until it fits in `cap` bytes, plus any `stale` ones.
    pub fn trim(dir: &Path, ext: &str, cap: u64, stale: impl Fn(&Path, &std::fs::Metadata) -> bool) -> (usize, u64) {
        let Ok(rd) = std::fs::read_dir(dir) else { return (0, 0) };
        let mut files: Vec<_> = rd.flatten().filter_map(|e| {
            let p = e.path();
            let m = e.metadata().ok()?;
            p.to_string_lossy().ends_with(ext).then_some((p, m))
        }).collect();
        files.sort_by_key(|(_, m)| m.modified().unwrap_or(SystemTime::UNIX_EPOCH));
        let mut total: u64 = files.iter().map(|(_, m)| m.len()).sum();
        let mut evicted = 0;
        for (p, m) in &files {
            if total > cap || stale(p, m) {
                if std::fs::remove_file(p).is_ok() { total -= m.len(); evicted += 1; }
            }
        }
        (evicted, total)
    }
}

/// No proxy settings on Android yet: direct connections through one shared client.
pub mod proxy {
    use std::sync::OnceLock;
    use std::time::Duration;
    pub const CONNECT: Duration = Duration::from_secs(15);
    pub struct Setting;
    impl Setting { pub fn resolve(&self) -> Option<url::Url> { None } }
    pub fn active() -> &'static Setting { &Setting }
    pub fn can_switch_exit() -> bool { false }
    pub async fn new_circuit(_available: impl AsyncFn(&reqwest::Client) -> bool) -> bool { false }
    pub fn http() -> reqwest::Client {
        static HTTP: OnceLock<reqwest::Client> = OnceLock::new();
        HTTP.get_or_init(|| reqwest::Client::builder()
            .connect_timeout(CONNECT)
            .pool_idle_timeout(Duration::from_secs(30))
            .read_timeout(Duration::from_secs(30))
            // The same browser the desktop app presents: InnerTube's WEB_REMIX client expects one.
            .user_agent(UA)
            .build()
            .unwrap_or_default()).clone()
    }
    pub const UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36";
}

/// The Cloudflare check some lyrics providers want runs in a desktop webview; skipped here.
pub mod turnstile {
    pub fn obtain(_profile_dir: std::path::PathBuf) -> anyhow::Result<String> {
        anyhow::bail!("lyrics verification isn't available on Android")
    }
}

pub mod deeplink { pub fn parse(_arg: &str) -> Option<String> { None } }
pub mod themes_site { pub fn theme_link(_word: &str) -> Option<String> { None } }
