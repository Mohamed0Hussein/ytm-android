//! Checks against the live service: `cargo run --example live`.
use serde_json::{Value, json};

fn call(m: &str, a: Value) -> Value {
    let v: Value = serde_json::from_str(&ytm_core::call(m, &a.to_string())).unwrap();
    assert!(v.get("error").is_none() || v.is_array(), "{m}: {v}");
    v
}

fn main() {
    assert_eq!(ytm_core::api::strip_id3(&[b'I', b'D', b'3', 4, 0, 0, 0, 0, 0, 2, 9, 9, 0xff, 0xf1]), &[0xff, 0xf1]);
    let s = ytm_core::api::m3u8(&[(0.0, "a".into()), (10.0, "b".into())], 15_000);
    assert!(s.contains("#EXTINF:10.000,\na\n#EXTINF:5.000,\nb\n#EXT-X-ENDLIST"), "{s}");

    let dir = std::env::temp_dir().join("ytm-core-live");
    call("init", json!({ "dataDir": dir }));
    let s = call("search", json!({ "q": "sia chandelier" }));
    let t = &s["tracks"][0];
    println!("search: {} ({}) + {} albums, {} artists", t["title"], t["id"], s["albums"].as_array().unwrap().len(), s["artists"].as_array().unwrap().len());
    let st = call("stream", json!({ "videoId": t["id"] }));
    println!("stream: kind={} ua={}", st["kind"], st["userAgent"]);
    if st["kind"] == "hls" {
        let m = std::fs::read_to_string(st["path"].as_str().unwrap()).unwrap();
        let seg = m.lines().find(|l| l.starts_with("http")).unwrap();
        let r = reqwest::blocking_get(seg, st["userAgent"].as_str().unwrap());
        println!("first segment: {r}");
    }
    let l = call("lyrics", json!({ "track": t }));
    println!("lyrics: provider={} sync={} lines={}", l["provider"], l["sync"], l["lines"].as_array().map_or(0, |v| v.len()));
    let h = call("home", json!({}));
    println!("home: {} shelves", h["shelves"].as_array().unwrap().len());
    let d = call("download", json!({ "videoId": t["id"], "dir": dir.join("dl") }));
    let p = d["path"].as_str().unwrap(); let b = std::fs::read(p).unwrap(); println!("download: {p} {} bytes, starts {:02x?}", b.len(), &b[..2]); assert_eq!(b[0], 0xff, "ADTS sync");
}

mod reqwest {
    pub fn blocking_get(url: &str, ua: &str) -> String {
        let rt = tokio::runtime::Runtime::new().unwrap();
        rt.block_on(async {
            let r = ::reqwest::Client::new().get(url).header("User-Agent", ua).send().await.unwrap();
            let status = r.status();
            let ct = r.headers().get("content-type").cloned();
            let b = r.bytes().await.unwrap();
            format!("{status} {ct:?} {} bytes, starts {:02x?}", b.len(), &b[..4.min(b.len())])
        })
    }
}
