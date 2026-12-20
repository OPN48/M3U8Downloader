use std::fs;
use std::path::PathBuf;
use std::time::{SystemTime, UNIX_EPOCH};

use m3u8downloader::merge::concatenate;
use m3u8downloader::playlist::{parse_playlist, Playlist};
use m3u8downloader::urlutil::{map_filename, segment_filename};

fn temp_dir() -> PathBuf {
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap()
        .as_nanos();
    let dir = std::env::temp_dir().join(format!("m3u8-merge-it-{nanos}"));
    fs::create_dir_all(&dir).unwrap();
    dir
}

fn media(text: &str) -> m3u8downloader::playlist::MediaPlaylist {
    match parse_playlist(text).unwrap() {
        Playlist::Media(m) => m,
        Playlist::Master(_) => panic!("expected media playlist"),
    }
}

#[test]
fn merge_ts_uses_index_prefixed_names() {
    let dir = temp_dir();
    let playlist = media("#EXTM3U\n#EXTINF:1,\none.ts\n#EXTINF:1,\ntwo.ts\n#EXT-X-ENDLIST\n");
    fs::write(dir.join(segment_filename(0, "one.ts")), b"ONE").unwrap();
    fs::write(dir.join(segment_filename(1, "two.ts")), b"TWO").unwrap();
    let out = dir.join("out.ts");
    concatenate(&playlist, &dir, &out).unwrap();
    assert_eq!(fs::read(&out).unwrap(), b"ONETWO");
    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn merge_fmp4_writes_map_before_fragments() {
    let dir = temp_dir();
    let playlist = media(
        "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:1,\na.m4s\n#EXTINF:1,\nb.m4s\n#EXT-X-ENDLIST\n",
    );
    let map_id = playlist.segments[0].map.as_ref().unwrap().id;
    fs::write(dir.join(map_filename(map_id, "init.mp4")), b"MAP").unwrap();
    fs::write(dir.join(segment_filename(0, "a.m4s")), b"AAA").unwrap();
    fs::write(dir.join(segment_filename(1, "b.m4s")), b"BBB").unwrap();
    let out = dir.join("out.mp4");
    concatenate(&playlist, &dir, &out).unwrap();
    assert_eq!(fs::read(&out).unwrap(), b"MAPAAABBB");
    let _ = fs::remove_dir_all(&dir);
}

#[test]
fn merge_rewrites_map_when_it_changes() {
    let dir = temp_dir();
    let playlist = media(
        "\
#EXTM3U
#EXT-X-MAP:URI=\"init1.mp4\"
#EXTINF:1,
a.m4s
#EXT-X-MAP:URI=\"init2.mp4\"
#EXTINF:1,
b.m4s
#EXT-X-ENDLIST
",
    );
    let id1 = playlist.segments[0].map.as_ref().unwrap().id;
    let id2 = playlist.segments[1].map.as_ref().unwrap().id;
    assert_ne!(id1, id2);
    fs::write(dir.join(map_filename(id1, "init1.mp4")), b"M1").unwrap();
    fs::write(dir.join(map_filename(id2, "init2.mp4")), b"M2").unwrap();
    fs::write(dir.join(segment_filename(0, "a.m4s")), b"A").unwrap();
    fs::write(dir.join(segment_filename(1, "b.m4s")), b"B").unwrap();
    let out = dir.join("out.mp4");
    concatenate(&playlist, &dir, &out).unwrap();
    assert_eq!(fs::read(&out).unwrap(), b"M1AM2B");
    let _ = fs::remove_dir_all(&dir);
}
