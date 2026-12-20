use std::collections::HashMap;

use crate::crypto::{iv_from_media_sequence, parse_iv};
use crate::error::{Error, Result};

#[derive(Debug, Clone, PartialEq)]
pub enum Playlist {
    Master(MasterPlaylist),
    Media(MediaPlaylist),
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MasterPlaylist {
    pub variants: Vec<Variant>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Variant {
    pub bandwidth: u64,
    pub uri: String,
    pub resolution: Option<String>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct MediaPlaylist {
    pub media_sequence: u64,
    pub endlist: bool,
    pub segments: Vec<Segment>,
    pub has_map: bool,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Segment {
    pub index: usize,
    pub media_sequence: u64,
    pub duration: f64,
    pub uri: String,
    pub byterange: Option<ByteRange>,
    pub key: Option<SegmentKey>,
    pub map: Option<MapInfo>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ByteRange {
    pub length: u64,
    pub offset: u64,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SegmentKey {
    pub method: KeyMethod,
    pub uri: String,
    pub iv: [u8; 16],
    pub explicit_iv: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum KeyMethod {
    Aes128,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MapInfo {
    pub id: usize,
    pub uri: String,
    pub byterange: Option<ByteRange>,
    pub key: Option<SegmentKey>,
}

#[derive(Debug, Clone)]
struct PendingKey {
    method: PendingMethod,
    uri: Option<String>,
    iv: Option<[u8; 16]>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum PendingMethod {
    None,
    Aes128,
    SampleAes,
}

#[derive(Debug, Clone)]
struct PendingMap {
    uri: String,
    byterange: Option<RawByteRange>,
}

#[derive(Debug, Clone, Copy)]
struct RawByteRange {
    length: u64,
    offset: Option<u64>,
}

pub fn parse_playlist(text: &str) -> Result<Playlist> {
    let text = text.strip_prefix('\u{feff}').unwrap_or(text);
    let lines: Vec<&str> = text.lines().map(|l| l.trim_end_matches('\r')).collect();
    let first = lines
        .iter()
        .map(|l| l.trim())
        .find(|l| !l.is_empty())
        .unwrap_or("");
    if first != "#EXTM3U" {
        return Err(Error::NotM3u8);
    }

    let is_master = lines.iter().any(|l| l.trim().starts_with("#EXT-X-STREAM-INF:"));
    if is_master {
        parse_master(&lines).map(Playlist::Master)
    } else {
        parse_media(&lines).map(Playlist::Media)
    }
}

pub fn select_best_variant(master: &MasterPlaylist) -> Result<&Variant> {
    master
        .variants
        .iter()
        .max_by_key(|v| v.bandwidth)
        .ok_or_else(|| Error::InvalidPlaylist("master playlist has no variants".into()))
}

fn parse_master(lines: &[&str]) -> Result<MasterPlaylist> {
    let mut variants = Vec::new();
    let mut pending: Option<(u64, Option<String>)> = None;

    for raw in lines {
        let line = raw.trim();
        if line.is_empty() {
            continue;
        }
        if let Some(attrs) = line.strip_prefix("#EXT-X-STREAM-INF:") {
            let map = parse_attribute_list(attrs)?;
            let bandwidth = map
                .get("BANDWIDTH")
                .ok_or_else(|| Error::InvalidPlaylist("EXT-X-STREAM-INF missing BANDWIDTH".into()))?
                .parse::<u64>()
                .map_err(|_| Error::InvalidPlaylist("invalid BANDWIDTH".into()))?;
            pending = Some((bandwidth, map.get("RESOLUTION").cloned()));
            continue;
        }
        if line.starts_with('#') {
            continue;
        }
        if let Some((bandwidth, resolution)) = pending.take() {
            variants.push(Variant {
                bandwidth,
                uri: line.to_string(),
                resolution,
            });
        }
    }

    if variants.is_empty() {
        return Err(Error::InvalidPlaylist(
            "master playlist has no EXT-X-STREAM-INF variants".into(),
        ));
    }
    Ok(MasterPlaylist { variants })
}

fn parse_media(lines: &[&str]) -> Result<MediaPlaylist> {
    let mut media_sequence = 0u64;
    let mut endlist = false;
    let mut segments = Vec::new();
    let mut pending_duration: Option<f64> = None;
    let mut pending_range: Option<RawByteRange> = None;
    let mut current_key: Option<PendingKey> = None;
    let mut current_map: Option<PendingMap> = None;
    let mut map_id = 0usize;
    let mut last_map_fingerprint: Option<(String, Option<RawByteRangeKey>)> = None;
    let mut last_range_end: HashMap<String, u64> = HashMap::new();
    let mut last_segment_uri: Option<String> = None;
    let mut last_segment_was_range = false;
    let mut saw_sample_aes = false;

    for raw in lines {
        let line = raw.trim();
        if line.is_empty() {
            continue;
        }

        if line == "#EXT-X-ENDLIST" {
            endlist = true;
            continue;
        }
        if let Some(v) = line.strip_prefix("#EXT-X-MEDIA-SEQUENCE:") {
            media_sequence = v.trim().parse::<u64>().map_err(|_| {
                Error::InvalidPlaylist(format!("invalid EXT-X-MEDIA-SEQUENCE: {v}"))
            })?;
            continue;
        }
        if let Some(v) = line.strip_prefix("#EXTINF:") {
            let dur = v.split(',').next().unwrap_or("").trim();
            pending_duration = Some(dur.parse::<f64>().map_err(|_| {
                Error::InvalidPlaylist(format!("invalid EXTINF duration: {dur}"))
            })?);
            continue;
        }
        if let Some(v) = line.strip_prefix("#EXT-X-BYTERANGE:") {
            pending_range = Some(parse_byterange(v.trim())?);
            continue;
        }
        if let Some(v) = line.strip_prefix("#EXT-X-KEY:") {
            let key = parse_key(v)?;
            if key.method == PendingMethod::SampleAes {
                saw_sample_aes = true;
            }
            current_key = Some(key);
            continue;
        }
        if let Some(v) = line.strip_prefix("#EXT-X-MAP:") {
            current_map = Some(parse_map(v)?);
            continue;
        }
        if line.starts_with('#') {
            continue;
        }

        if saw_sample_aes {
            return Err(Error::SampleAes);
        }

        let duration = pending_duration.take().ok_or_else(|| {
            Error::InvalidPlaylist(format!("segment URI without EXTINF: {line}"))
        })?;
        let uri = line.to_string();
        let index = segments.len();
        let seq = media_sequence + index as u64;

        let byterange = match pending_range.take() {
            Some(raw) => Some(resolve_byterange(
                raw,
                &uri,
                last_segment_uri.as_deref(),
                last_segment_was_range,
                &last_range_end,
            )?),
            None => None,
        };
        if let Some(range) = &byterange {
            last_range_end.insert(uri.clone(), range.offset + range.length);
            last_segment_was_range = true;
        } else {
            last_segment_was_range = false;
        }
        last_segment_uri = Some(uri.clone());

        let key = match current_key.as_ref() {
            Some(k) if k.method == PendingMethod::Aes128 => {
                let key_uri = k.uri.clone().ok_or_else(|| {
                    Error::InvalidPlaylist("AES-128 EXT-X-KEY missing URI".into())
                })?;
                let (iv, explicit_iv) = match k.iv {
                    Some(iv) => (iv, true),
                    None => (iv_from_media_sequence(seq), false),
                };
                Some(SegmentKey {
                    method: KeyMethod::Aes128,
                    uri: key_uri,
                    iv,
                    explicit_iv,
                })
            }
            Some(k) if k.method == PendingMethod::SampleAes => return Err(Error::SampleAes),
            _ => None,
        };

        let map = if let Some(pending) = current_map.as_ref() {
            let fingerprint = (
                pending.uri.clone(),
                pending.byterange.map(|r| RawByteRangeKey {
                    length: r.length,
                    offset: r.offset,
                }),
            );
            if last_map_fingerprint.as_ref() != Some(&fingerprint) {
                map_id += 1;
                last_map_fingerprint = Some(fingerprint);
            }
            let map_range = match pending.byterange {
                Some(raw) => Some(resolve_map_byterange(raw)?),
                None => None,
            };
            let map_key = match current_key.as_ref() {
                Some(k) if k.method == PendingMethod::Aes128 => {
                    let key_uri = k.uri.clone().ok_or_else(|| {
                        Error::InvalidPlaylist("AES-128 EXT-X-KEY missing URI".into())
                    })?;
                    // RFC 8216: encrypted MAP requires an IV attribute.
                    let iv = k.iv.ok_or_else(|| {
                        Error::InvalidPlaylist(
                            "encrypted EXT-X-MAP requires IV on EXT-X-KEY".into(),
                        )
                    })?;
                    Some(SegmentKey {
                        method: KeyMethod::Aes128,
                        uri: key_uri,
                        iv,
                        explicit_iv: true,
                    })
                }
                _ => None,
            };
            Some(MapInfo {
                id: map_id,
                uri: pending.uri.clone(),
                byterange: map_range,
                key: map_key,
            })
        } else {
            None
        };

        segments.push(Segment {
            index,
            media_sequence: seq,
            duration,
            uri,
            byterange,
            key,
            map,
        });
    }

    if saw_sample_aes {
        return Err(Error::SampleAes);
    }
    if segments.is_empty() {
        return Err(Error::InvalidPlaylist(
            "media playlist has no segments".into(),
        ));
    }

    let has_map = segments.iter().any(|s| s.map.is_some());
    Ok(MediaPlaylist {
        media_sequence,
        endlist,
        segments,
        has_map,
    })
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
struct RawByteRangeKey {
    length: u64,
    offset: Option<u64>,
}

fn parse_key(attrs: &str) -> Result<PendingKey> {
    let map = parse_attribute_list(attrs)?;
    let method = map
        .get("METHOD")
        .ok_or_else(|| Error::InvalidPlaylist("EXT-X-KEY missing METHOD".into()))?;
    let method = match method.as_str() {
        "NONE" => PendingMethod::None,
        "AES-128" => PendingMethod::Aes128,
        "SAMPLE-AES" | "SAMPLE-AES-CTR" => PendingMethod::SampleAes,
        other => {
            return Err(Error::InvalidPlaylist(format!(
                "unsupported EXT-X-KEY METHOD: {other}"
            )))
        }
    };
    if method == PendingMethod::None {
        return Ok(PendingKey {
            method,
            uri: None,
            iv: None,
        });
    }
    let uri = map.get("URI").cloned();
    let iv = match map.get("IV") {
        Some(v) => Some(parse_iv(v)?),
        None => None,
    };
    Ok(PendingKey { method, uri, iv })
}

fn parse_map(attrs: &str) -> Result<PendingMap> {
    let map = parse_attribute_list(attrs)?;
    let uri = map
        .get("URI")
        .cloned()
        .ok_or_else(|| Error::InvalidPlaylist("EXT-X-MAP missing URI".into()))?;
    let byterange = match map.get("BYTERANGE") {
        Some(v) => Some(parse_byterange(v)?),
        None => None,
    };
    Ok(PendingMap { uri, byterange })
}

fn parse_byterange(value: &str) -> Result<RawByteRange> {
    let value = value.trim().trim_matches('"');
    let (length_s, offset_s) = match value.split_once('@') {
        Some((n, o)) => (n, Some(o)),
        None => (value, None),
    };
    let length = length_s
        .trim()
        .parse::<u64>()
        .map_err(|_| Error::InvalidPlaylist(format!("invalid BYTERANGE length: {value}")))?;
    let offset = match offset_s {
        Some(o) => Some(
            o.trim()
                .parse::<u64>()
                .map_err(|_| Error::InvalidPlaylist(format!("invalid BYTERANGE offset: {value}")))?,
        ),
        None => None,
    };
    Ok(RawByteRange { length, offset })
}

fn resolve_byterange(
    raw: RawByteRange,
    uri: &str,
    last_uri: Option<&str>,
    last_was_range: bool,
    last_range_end: &HashMap<String, u64>,
) -> Result<ByteRange> {
    let offset = match raw.offset {
        Some(o) => o,
        None => {
            if !last_was_range || last_uri != Some(uri) {
                return Err(Error::InvalidPlaylist(
                    "EXT-X-BYTERANGE without offset requires a previous sub-range of the same URI"
                        .into(),
                ));
            }
            *last_range_end.get(uri).ok_or_else(|| {
                Error::InvalidPlaylist("cannot resolve BYTERANGE offset".into())
            })?
        }
    };
    Ok(ByteRange {
        length: raw.length,
        offset,
    })
}

fn resolve_map_byterange(raw: RawByteRange) -> Result<ByteRange> {
    Ok(ByteRange {
        length: raw.length,
        offset: raw.offset.unwrap_or(0),
    })
}

pub fn parse_attribute_list(input: &str) -> Result<HashMap<String, String>> {
    let mut attrs = HashMap::new();
    let chars: Vec<char> = input.chars().collect();
    let mut i = 0;
    while i < chars.len() {
        while i < chars.len() && (chars[i] == ',' || chars[i].is_whitespace()) {
            i += 1;
        }
        if i >= chars.len() {
            break;
        }
        let key_start = i;
        while i < chars.len() && chars[i] != '=' {
            i += 1;
        }
        if i >= chars.len() {
            return Err(Error::InvalidPlaylist(format!(
                "attribute without value: {input}"
            )));
        }
        let key: String = chars[key_start..i].iter().collect::<String>().trim().to_string();
        i += 1; // '='
        let value = if i < chars.len() && chars[i] == '"' {
            i += 1;
            let start = i;
            while i < chars.len() && chars[i] != '"' {
                i += 1;
            }
            let v: String = chars[start..i].iter().collect();
            if i < chars.len() {
                i += 1;
            }
            v
        } else {
            let start = i;
            while i < chars.len() && chars[i] != ',' {
                i += 1;
            }
            chars[start..i].iter().collect::<String>().trim().to_string()
        };
        attrs.insert(key, value);
    }
    Ok(attrs)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_simple_media() {
        let text = "\
#EXTM3U
#EXT-X-MEDIA-SEQUENCE:0
#EXTINF:9.0,
seg0.ts
#EXTINF:9.0,
seg1.ts
#EXT-X-ENDLIST
";
        match parse_playlist(text).unwrap() {
            Playlist::Media(m) => {
                assert_eq!(m.segments.len(), 2);
                assert!(m.endlist);
                assert_eq!(m.segments[0].uri, "seg0.ts");
            }
            Playlist::Master(_) => panic!("expected media"),
        }
    }

    #[test]
    fn master_picks_highest_bandwidth() {
        let text = "\
#EXTM3U
#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
low/index.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=2400000,CODECS=\"avc1.4d401e,mp4a.40.2\"
high/index.m3u8
";
        match parse_playlist(text).unwrap() {
            Playlist::Master(m) => {
                let best = select_best_variant(&m).unwrap();
                assert_eq!(best.bandwidth, 2400000);
                assert_eq!(best.uri, "high/index.m3u8");
            }
            Playlist::Media(_) => panic!("expected master"),
        }
    }
}
