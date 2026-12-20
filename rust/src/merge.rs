use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::process::Command;

use crate::error::{Error, Result};
use crate::playlist::MediaPlaylist;
use crate::urlutil::{map_filename, segment_filename};

pub struct MergeResult {
    pub concat_path: PathBuf,
    pub output_path: PathBuf,
    pub used_ffmpeg: bool,
}

pub fn merge_playlist(
    media: &MediaPlaylist,
    dir: &Path,
    output_stem: &Path,
) -> Result<MergeResult> {
    let concat_ext = if media.has_map { "mp4" } else { "ts" };
    let concat_path = with_ext(output_stem, concat_ext);
    concatenate(media, dir, &concat_path)?;

    let mp4_path = with_ext(output_stem, "mp4");
    if ffmpeg_available() {
        match remux_with_ffmpeg(&concat_path, &mp4_path) {
            Ok(()) => {
                if concat_path != mp4_path {
                    let _ = fs::remove_file(&concat_path);
                }
                return Ok(MergeResult {
                    concat_path: mp4_path.clone(),
                    output_path: mp4_path,
                    used_ffmpeg: true,
                });
            }
            Err(err) => {
                eprintln!("warning: ffmpeg remux failed ({err}); keeping concatenated file");
            }
        }
    } else {
        eprintln!(
            "ffmpeg not found; wrote concatenated {} (install ffmpeg to remux to MP4)",
            concat_path.display()
        );
    }

    Ok(MergeResult {
        concat_path: concat_path.clone(),
        output_path: concat_path,
        used_ffmpeg: false,
    })
}

pub fn concatenate(media: &MediaPlaylist, dir: &Path, output: &Path) -> Result<()> {
    if let Some(parent) = output.parent() {
        if !parent.as_os_str().is_empty() {
            fs::create_dir_all(parent)?;
        }
    }
    let mut out = File::create(output)?;
    let mut last_map_id: Option<usize> = None;
    let mut buf = vec![0u8; 64 * 1024];

    for segment in &media.segments {
        if let Some(map) = &segment.map {
            if last_map_id != Some(map.id) {
                let map_path = dir.join(map_filename(map.id, &map.uri));
                append_file(&mut out, &map_path, &mut buf)?;
                last_map_id = Some(map.id);
            }
        }
        let seg_path = dir.join(segment_filename(segment.index, &segment.uri));
        append_file(&mut out, &seg_path, &mut buf)?;
    }
    out.flush()?;
    Ok(())
}

fn append_file(out: &mut File, path: &Path, buf: &mut [u8]) -> Result<()> {
    let mut input = File::open(path).map_err(|e| {
        Error::Message(format!("cannot open {} for merge: {e}", path.display()))
    })?;
    loop {
        let n = input.read(buf)?;
        if n == 0 {
            break;
        }
        out.write_all(&buf[..n])?;
    }
    Ok(())
}

pub fn ffmpeg_available() -> bool {
    Command::new("ffmpeg")
        .arg("-version")
        .stdout(std::process::Stdio::null())
        .stderr(std::process::Stdio::null())
        .status()
        .map(|s| s.success())
        .unwrap_or(false)
}

fn remux_with_ffmpeg(input: &Path, output: &Path) -> Result<()> {
    let status = Command::new("ffmpeg")
        .args([
            "-y",
            "-hide_banner",
            "-loglevel",
            "error",
            "-i",
        ])
        .arg(input)
        .args(["-c", "copy"])
        .arg(output)
        .status()?;
    if status.success() {
        Ok(())
    } else {
        Err(Error::Message(format!(
            "ffmpeg exited with {status} while remuxing {}",
            input.display()
        )))
    }
}

pub fn output_stem(dir: &Path, name: &str) -> PathBuf {
    let trimmed = name.trim();
    let stem = Path::new(trimmed)
        .file_stem()
        .and_then(|s| s.to_str())
        .filter(|s| !s.is_empty())
        .unwrap_or("new");
    dir.join(stem)
}

fn with_ext(stem: &Path, ext: &str) -> PathBuf {
    let mut path = stem.to_path_buf();
    path.set_extension(ext);
    path
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::playlist::{parse_playlist, Playlist};
    use std::time::{SystemTime, UNIX_EPOCH};

    fn temp_dir() -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let dir = std::env::temp_dir().join(format!("m3u8-merge-{nanos}"));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn merges_ts_segments_in_order() {
        let dir = temp_dir();
        let playlist = match parse_playlist(
            "#EXTM3U\n#EXTINF:1,\na.ts\n#EXTINF:1,\nb.ts\n#EXT-X-ENDLIST\n",
        )
        .unwrap()
        {
            Playlist::Media(m) => m,
            _ => panic!("media"),
        };
        fs::write(dir.join(segment_filename(0, "a.ts")), b"AAA").unwrap();
        fs::write(dir.join(segment_filename(1, "b.ts")), b"BBB").unwrap();
        let out = dir.join("merged.ts");
        concatenate(&playlist, &dir, &out).unwrap();
        assert_eq!(fs::read(&out).unwrap(), b"AAABBB");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn merges_fmp4_init_then_fragments() {
        let dir = temp_dir();
        let playlist = match parse_playlist(
            "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:1,\ns0.m4s\n#EXTINF:1,\ns1.m4s\n#EXT-X-ENDLIST\n",
        )
        .unwrap()
        {
            Playlist::Media(m) => m,
            _ => panic!("media"),
        };
        let map_id = playlist.segments[0].map.as_ref().unwrap().id;
        fs::write(dir.join(map_filename(map_id, "init.mp4")), b"INIT").unwrap();
        fs::write(dir.join(segment_filename(0, "s0.m4s")), b"AAA").unwrap();
        fs::write(dir.join(segment_filename(1, "s1.m4s")), b"BBB").unwrap();
        let out = dir.join("merged.mp4");
        concatenate(&playlist, &dir, &out).unwrap();
        assert_eq!(fs::read(&out).unwrap(), b"INITAAABBB");
        let _ = fs::remove_dir_all(&dir);
    }
}
