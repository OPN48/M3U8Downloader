use std::collections::HashMap;
use std::fs::{self, File};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::thread;

use reqwest::blocking::Client;

use crate::crypto::decrypt_aes128_cbc;
use crate::error::{Error, Result};
use crate::http::{fetch_bytes, fetch_text, HttpOptions};
use crate::playlist::{
    parse_playlist, select_best_variant, MapInfo, MediaPlaylist, Playlist, Segment, SegmentKey,
};
use crate::urlutil::{map_filename, resolve_url, segment_filename};

const MAX_MASTER_HOPS: usize = 8;

pub struct LoadedPlaylist {
    pub url: String,
    pub media: MediaPlaylist,
}

pub fn load_media_playlist(
    client: &Client,
    start_url: &str,
    opts: &HttpOptions,
) -> Result<LoadedPlaylist> {
    let mut url = start_url.to_string();
    for hop in 0..MAX_MASTER_HOPS {
        let text = fetch_text(client, &url, opts)?;
        match parse_playlist(&text)? {
            Playlist::Media(media) => {
                if !media.endlist {
                    eprintln!(
                        "warning: playlist has no #EXT-X-ENDLIST; downloading the current snapshot ({} segments)",
                        media.segments.len()
                    );
                }
                return Ok(LoadedPlaylist { url, media });
            }
            Playlist::Master(master) => {
                let best = select_best_variant(&master)?;
                let next = resolve_url(&url, &best.uri)?;
                eprintln!(
                    "master playlist hop {}: selected BANDWIDTH={} -> {}",
                    hop + 1,
                    best.bandwidth,
                    next
                );
                if next == url {
                    return Err(Error::InvalidPlaylist(
                        "master playlist variant resolves to itself".into(),
                    ));
                }
                url = next;
            }
        }
    }
    Err(Error::InvalidPlaylist(format!(
        "exceeded {MAX_MASTER_HOPS} master playlist redirects"
    )))
}

pub fn download_playlist(
    client: &Client,
    loaded: &LoadedPlaylist,
    dir: &Path,
    threads: usize,
    opts: &HttpOptions,
) -> Result<()> {
    fs::create_dir_all(dir)?;
    let threads = threads.max(1);
    let key_cache: Arc<Mutex<HashMap<String, Vec<u8>>>> = Arc::new(Mutex::new(HashMap::new()));

    let mut jobs = Vec::new();
    let mut seen_maps = HashMap::new();
    for segment in &loaded.media.segments {
        if let Some(map) = &segment.map {
            if seen_maps.insert(map.id, ()).is_none() {
                jobs.push(Job::Map(map.clone()));
            }
        }
        jobs.push(Job::Segment(segment.clone()));
    }

    let jobs = Arc::new(jobs);
    let next = Arc::new(AtomicUsize::new(0));
    let errors: Arc<Mutex<Vec<String>>> = Arc::new(Mutex::new(Vec::new()));
    let done = Arc::new(AtomicUsize::new(0));
    let total = jobs.len();

    let mut handles = Vec::new();
    for _ in 0..threads {
        let client = client.clone();
        let jobs = Arc::clone(&jobs);
        let next = Arc::clone(&next);
        let errors = Arc::clone(&errors);
        let done = Arc::clone(&done);
        let key_cache = Arc::clone(&key_cache);
        let opts = opts.clone();
        let dir = dir.to_path_buf();
        let playlist_url = loaded.url.clone();

        handles.push(thread::spawn(move || loop {
            let i = next.fetch_add(1, Ordering::SeqCst);
            if i >= jobs.len() {
                break;
            }
            let result = match &jobs[i] {
                Job::Map(map) => download_map(
                    &client,
                    &playlist_url,
                    map,
                    &dir,
                    &opts,
                    &key_cache,
                ),
                Job::Segment(segment) => download_segment(
                    &client,
                    &playlist_url,
                    segment,
                    &dir,
                    &opts,
                    &key_cache,
                ),
            };
            match result {
                Ok(skipped) => {
                    let n = done.fetch_add(1, Ordering::SeqCst) + 1;
                    let label = match &jobs[i] {
                        Job::Map(map) => map_filename(map.id, &map.uri),
                        Job::Segment(seg) => segment_filename(seg.index, &seg.uri),
                    };
                    if skipped {
                        eprintln!("[{n}/{total}] skip {label}");
                    } else {
                        eprintln!("[{n}/{total}] saved {label}");
                    }
                }
                Err(err) => {
                    errors.lock().unwrap().push(err.to_string());
                }
            }
        }));
    }

    for handle in handles {
        handle
            .join()
            .map_err(|_| Error::Message("download worker panicked".into()))?;
    }

    let errors = errors.lock().unwrap();
    if !errors.is_empty() {
        return Err(Error::Message(format!(
            "{} download error(s); first: {}",
            errors.len(),
            errors[0]
        )));
    }
    Ok(())
}

#[derive(Clone)]
enum Job {
    Map(MapInfo),
    Segment(Segment),
}

fn download_map(
    client: &Client,
    playlist_url: &str,
    map: &MapInfo,
    dir: &Path,
    opts: &HttpOptions,
    key_cache: &Mutex<HashMap<String, Vec<u8>>>,
) -> Result<bool> {
    let dest = dir.join(map_filename(map.id, &map.uri));
    if is_complete(&dest) {
        return Ok(true);
    }
    let url = resolve_url(playlist_url, &map.uri)?;
    let mut data = fetch_bytes(client, &url, opts, map.byterange.as_ref())?;
    if let Some(key) = &map.key {
        data = decrypt_with_key(client, playlist_url, key, &data, opts, key_cache)?;
    }
    write_atomic(&dest, &data)?;
    Ok(false)
}

fn download_segment(
    client: &Client,
    playlist_url: &str,
    segment: &Segment,
    dir: &Path,
    opts: &HttpOptions,
    key_cache: &Mutex<HashMap<String, Vec<u8>>>,
) -> Result<bool> {
    let dest = dir.join(segment_filename(segment.index, &segment.uri));
    if is_complete(&dest) {
        return Ok(true);
    }
    let url = resolve_url(playlist_url, &segment.uri)?;
    let mut data = fetch_bytes(client, &url, opts, segment.byterange.as_ref())?;
    if let Some(key) = &segment.key {
        data = decrypt_with_key(client, playlist_url, key, &data, opts, key_cache)?;
    }
    write_atomic(&dest, &data)?;
    Ok(false)
}

fn decrypt_with_key(
    client: &Client,
    playlist_url: &str,
    key: &SegmentKey,
    data: &[u8],
    opts: &HttpOptions,
    key_cache: &Mutex<HashMap<String, Vec<u8>>>,
) -> Result<Vec<u8>> {
    let key_url = resolve_url(playlist_url, &key.uri)?;
    let key_bytes = {
        let cache = key_cache.lock().unwrap();
        if let Some(existing) = cache.get(&key_url) {
            existing.clone()
        } else {
            drop(cache);
            let fetched = fetch_bytes(client, &key_url, opts, None)?;
            if fetched.len() != 16 {
                return Err(Error::InvalidKeyLength(fetched.len()));
            }
            let mut cache = key_cache.lock().unwrap();
            cache.insert(key_url.clone(), fetched.clone());
            fetched
        }
    };
    decrypt_aes128_cbc(&key_bytes, &key.iv, data)
}

fn is_complete(path: &Path) -> bool {
    fs::metadata(path)
        .map(|m| m.is_file() && m.len() > 0)
        .unwrap_or(false)
}

fn write_atomic(dest: &Path, data: &[u8]) -> Result<()> {
    let tmp = tmp_path(dest);
    {
        let mut file = File::create(&tmp)?;
        file.write_all(data)?;
        file.sync_all()?;
    }
    fs::rename(&tmp, dest)?;
    Ok(())
}

fn tmp_path(dest: &Path) -> PathBuf {
    let mut tmp = dest.as_os_str().to_os_string();
    tmp.push(".part");
    PathBuf::from(tmp)
}
