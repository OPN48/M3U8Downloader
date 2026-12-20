use std::fs;
use std::path::{Path, PathBuf};

use m3u8downloader::crypto::iv_to_hex;
use m3u8downloader::error::Error;
use m3u8downloader::playlist::{parse_playlist, select_best_variant, Playlist};
use m3u8downloader::urlutil::resolve_url;

fn testdata_dir() -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("../testdata")
}

fn read_fixture(name: &str) -> Option<String> {
    let path = testdata_dir().join(name);
    fs::read_to_string(path).ok()
}

fn media(name: &str) -> m3u8downloader::playlist::MediaPlaylist {
    let text = read_fixture(name).unwrap_or_else(|| panic!("missing testdata/{name}"));
    match parse_playlist(&text).unwrap() {
        Playlist::Media(m) => m,
        Playlist::Master(_) => panic!("{name} should be a media playlist"),
    }
}

#[test]
fn testdata_media_simple() {
    let Some(_) = read_fixture("media_simple.m3u8") else {
        eprintln!("skip: testdata/media_simple.m3u8 not present");
        return;
    };
    let m = media("media_simple.m3u8");
    assert!(m.endlist);
    assert_eq!(m.media_sequence, 0);
    assert_eq!(m.segments.len(), 3);
    let uris: Vec<_> = m.segments.iter().map(|s| s.uri.as_str()).collect();
    assert_eq!(uris, ["seg0.ts", "seg1.ts", "seg2.ts"]);
    assert!(m.segments.iter().all(|s| s.key.is_none()));
}

#[test]
fn testdata_media_paths_and_resolution() {
    let Some(_) = read_fixture("media_paths.m3u8") else {
        eprintln!("skip: testdata/media_paths.m3u8 not present");
        return;
    };
    let m = media("media_paths.m3u8");
    assert_eq!(m.media_sequence, 10);
    assert_eq!(m.segments.len(), 5);
    let uris: Vec<_> = m.segments.iter().map(|s| s.uri.as_str()).collect();
    assert_eq!(
        uris,
        [
            "clips/rel.ts",
            "/media/root.ts",
            "https://cdn.example.com/hls/abs-https.ts",
            "http://cdn.example.com/hls/abs-http.ts",
            "clips/query.ts?token=abc123&n=1"
        ]
    );
    assert_eq!(m.segments[0].media_sequence, 10);
    assert_eq!(m.segments[4].media_sequence, 14);

    let base = "https://playlist.example.com/a/b/media_paths.m3u8";
    assert_eq!(
        resolve_url(base, &m.segments[0].uri).unwrap(),
        "https://playlist.example.com/a/b/clips/rel.ts"
    );
    assert_eq!(
        resolve_url(base, &m.segments[1].uri).unwrap(),
        "https://playlist.example.com/media/root.ts"
    );
    assert_eq!(
        resolve_url(base, &m.segments[2].uri).unwrap(),
        "https://cdn.example.com/hls/abs-https.ts"
    );
    assert_eq!(
        resolve_url(base, &m.segments[4].uri).unwrap(),
        "https://playlist.example.com/a/b/clips/query.ts?token=abc123&n=1"
    );
}

#[test]
fn testdata_master_highest_bandwidth() {
    let Some(text) = read_fixture("master.m3u8") else {
        eprintln!("skip: testdata/master.m3u8 not present");
        return;
    };
    match parse_playlist(&text).unwrap() {
        Playlist::Master(master) => {
            assert_eq!(master.variants.len(), 3);
            let best = select_best_variant(&master).unwrap();
            assert_eq!(best.bandwidth, 2_400_000);
            assert_eq!(best.uri, "high/index.m3u8");
        }
        Playlist::Media(_) => panic!("master.m3u8 should be a master playlist"),
    }
}

#[test]
fn testdata_master_root_relative() {
    let Some(text) = read_fixture("master_root_relative.m3u8") else {
        eprintln!("skip: testdata/master_root_relative.m3u8 not present");
        return;
    };
    match parse_playlist(&text).unwrap() {
        Playlist::Master(master) => {
            let best = select_best_variant(&master).unwrap();
            assert_eq!(best.bandwidth, 1_500_000);
            assert_eq!(best.uri, "/path/index.m3u8");
            let resolved =
                resolve_url("https://cdn.example.com/vod/show/master.m3u8", &best.uri).unwrap();
            assert_eq!(resolved, "https://cdn.example.com/path/index.m3u8");
        }
        Playlist::Media(_) => panic!("expected master"),
    }
}

#[test]
fn testdata_aes128_iv_from_media_sequence() {
    let Some(_) = read_fixture("media_aes128_no_iv.m3u8") else {
        eprintln!("skip: testdata/media_aes128_no_iv.m3u8 not present");
        return;
    };
    let m = media("media_aes128_no_iv.m3u8");
    assert_eq!(m.media_sequence, 5);
    assert_eq!(m.segments.len(), 3);
    let expected = [
        "0x00000000000000000000000000000005",
        "0x00000000000000000000000000000006",
        "0x00000000000000000000000000000007",
    ];
    for (seg, iv) in m.segments.iter().zip(expected) {
        let key = seg.key.as_ref().expect("AES-128 key");
        assert_eq!(key.uri, "https://example.com/keys/enc.key");
        assert!(!key.explicit_iv);
        assert_eq!(iv_to_hex(&key.iv), iv);
    }
}

#[test]
fn testdata_aes128_explicit_iv() {
    let Some(_) = read_fixture("media_aes128_with_iv.m3u8") else {
        eprintln!("skip: testdata/media_aes128_with_iv.m3u8 not present");
        return;
    };
    let m = media("media_aes128_with_iv.m3u8");
    assert_eq!(m.segments.len(), 2);
    for seg in &m.segments {
        let key = seg.key.as_ref().expect("AES-128 key");
        assert_eq!(key.uri, "enc.key");
        assert!(key.explicit_iv);
        assert_eq!(iv_to_hex(&key.iv), "0x0123456789ABCDEF0123456789ABCDEF");
    }
}

#[test]
fn testdata_aes128_rotation_and_none() {
    let Some(_) = read_fixture("media_aes128_rotate.m3u8") else {
        eprintln!("skip: testdata/media_aes128_rotate.m3u8 not present");
        return;
    };
    let m = media("media_aes128_rotate.m3u8");
    assert_eq!(m.segments.len(), 4);

    let a = m.segments[0].key.as_ref().unwrap();
    assert_eq!(m.segments[0].uri, "a.ts");
    assert_eq!(a.uri, "key1.bin");
    assert_eq!(iv_to_hex(&a.iv), "0x00000000000000000000000000000000");

    let b = m.segments[1].key.as_ref().unwrap();
    assert_eq!(m.segments[1].uri, "b.ts");
    assert_eq!(b.uri, "key1.bin");
    assert_eq!(iv_to_hex(&b.iv), "0x00000000000000000000000000000001");

    let c = m.segments[2].key.as_ref().unwrap();
    assert_eq!(m.segments[2].uri, "c.ts");
    assert_eq!(c.uri, "key2.bin");
    assert_eq!(iv_to_hex(&c.iv), "0x00000000000000000000000000000001");

    assert_eq!(m.segments[3].uri, "d.ts");
    assert!(m.segments[3].key.is_none());
}

#[test]
fn testdata_map_fmp4() {
    let Some(_) = read_fixture("media_map_fmp4.m3u8") else {
        eprintln!("skip: testdata/media_map_fmp4.m3u8 not present");
        return;
    };
    let m = media("media_map_fmp4.m3u8");
    assert!(m.has_map);
    assert_eq!(m.segments.len(), 3);
    let uris: Vec<_> = m.segments.iter().map(|s| s.uri.as_str()).collect();
    assert_eq!(uris, ["seg0.m4s", "seg1.m4s", "seg2.mp4"]);
    for seg in &m.segments {
        let map = seg.map.as_ref().expect("EXT-X-MAP");
        assert_eq!(map.uri, "init.mp4");
    }
}

#[test]
fn testdata_byterange() {
    let Some(_) = read_fixture("media_byterange.m3u8") else {
        eprintln!("skip: testdata/media_byterange.m3u8 not present");
        return;
    };
    let m = media("media_byterange.m3u8");
    assert_eq!(m.segments.len(), 3);
    let r0 = m.segments[0].byterange.as_ref().unwrap();
    assert_eq!(m.segments[0].uri, "file.ts");
    assert_eq!(r0.length, 75232);
    assert_eq!(r0.offset, 0);
    let r1 = m.segments[1].byterange.as_ref().unwrap();
    assert_eq!(m.segments[1].uri, "file.ts");
    assert_eq!(r1.length, 82112);
    assert_eq!(r1.offset, 75232);
    let r2 = m.segments[2].byterange.as_ref().unwrap();
    assert_eq!(m.segments[2].uri, "other.ts");
    assert_eq!(r2.length, 69864);
    assert_eq!(r2.offset, 200000);
}

#[test]
fn testdata_sample_aes_rejected() {
    let Some(text) = read_fixture("media_sample_aes.m3u8") else {
        eprintln!("skip: testdata/media_sample_aes.m3u8 not present");
        return;
    };
    let err = parse_playlist(&text).unwrap_err();
    assert!(matches!(err, Error::SampleAes), "got {err:?}");
}

#[test]
fn testdata_live_without_endlist() {
    let Some(_) = read_fixture("media_live_no_endlist.m3u8") else {
        eprintln!("skip: testdata/media_live_no_endlist.m3u8 not present");
        return;
    };
    let m = media("media_live_no_endlist.m3u8");
    assert!(!m.endlist);
    assert_eq!(m.media_sequence, 100);
    assert_eq!(m.segments.len(), 3);
    let uris: Vec<_> = m.segments.iter().map(|s| s.uri.as_str()).collect();
    assert_eq!(uris, ["live100.ts", "live101.ts", "live102.ts"]);
}

#[test]
fn inline_sample_aes_is_rejected() {
    let text = "\
#EXTM3U
#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://key\"
#EXTINF:1,
seg0.ts
#EXT-X-ENDLIST
";
    assert!(matches!(parse_playlist(text).unwrap_err(), Error::SampleAes));
}
