use std::path::{Path, PathBuf};

use url::Url;

use crate::error::{Error, Result};

/// Resolve an HLS URI against a playlist URL.
///
/// Handles absolute `http(s)` URIs, scheme-relative `//host/...`,
/// root-relative `/path`, and relative paths. Query strings are preserved.
pub fn resolve_url(base: &str, reference: &str) -> Result<String> {
    let reference = reference.trim();
    if reference.is_empty() {
        return Err(Error::InvalidUrl("empty URI".into()));
    }

    if let Ok(abs) = Url::parse(reference) {
        if abs.scheme() == "http" || abs.scheme() == "https" || abs.scheme() == "file" {
            return Ok(abs.to_string());
        }
    }

    let base_url = parse_base(base)?;

    if let Some(rest) = reference.strip_prefix("//") {
        let joined = format!("{}://{}", base_url.scheme(), rest);
        return Url::parse(&joined)
            .map(|u| u.to_string())
            .map_err(|e| Error::InvalidUrl(format!("{reference}: {e}")));
    }

    base_url
        .join(reference)
        .map(|u| u.to_string())
        .map_err(|e| Error::InvalidUrl(format!("cannot resolve {reference} against {base}: {e}")))
}

pub fn parse_base(base: &str) -> Result<Url> {
    if let Ok(url) = Url::parse(base) {
        return Ok(url);
    }
    let path = Path::new(base);
    let abs = if path.is_absolute() {
        path.to_path_buf()
    } else {
        std::env::current_dir()?.join(path)
    };
    Url::from_file_path(&abs).map_err(|_| Error::InvalidUrl(format!("invalid base URL: {base}")))
}

/// Turn a CLI `-u` value into an absolute http(s)/file URL.
pub fn normalize_input_url(input: &str) -> Result<String> {
    let input = input.trim();
    if input.starts_with("http://") || input.starts_with("https://") || input.starts_with("file://")
    {
        return Url::parse(input)
            .map(|u| u.to_string())
            .map_err(|e| Error::InvalidUrl(format!("{input}: {e}")));
    }

    let path = PathBuf::from(input);
    if path.exists() {
        let abs = std::fs::canonicalize(&path)?;
        return Url::from_file_path(&abs)
            .map(|u| u.to_string())
            .map_err(|_| Error::InvalidUrl(format!("invalid local path: {input}")));
    }

    Err(Error::InvalidUrl(format!(
        "URL must be http(s), file://, or an existing local path: {input}"
    )))
}

pub fn uri_basename(uri: &str) -> String {
    let without_query = uri.split('?').next().unwrap_or(uri);
    let without_frag = without_query.split('#').next().unwrap_or(without_query);
    let name = without_frag
        .rsplit('/')
        .next()
        .filter(|s| !s.is_empty())
        .unwrap_or("segment");
    sanitize_filename(name)
}

pub fn sanitize_filename(name: &str) -> String {
    let cleaned: String = name
        .chars()
        .map(|c| match c {
            'A'..='Z' | 'a'..='z' | '0'..='9' | '.' | '-' | '_' => c,
            _ => '_',
        })
        .collect();
    if cleaned.is_empty() || cleaned == "." || cleaned == ".." {
        "segment".into()
    } else {
        cleaned
    }
}

pub fn segment_filename(index: usize, uri: &str) -> String {
    format!("{:05}_{}", index, uri_basename(uri))
}

pub fn map_filename(map_id: usize, uri: &str) -> String {
    format!("map_{:05}_{}", map_id, uri_basename(uri))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn resolves_relative_root_absolute_and_query() {
        let base = "https://cdn.example.com/a/b/index.m3u8?x=1";
        assert_eq!(
            resolve_url(base, "clips/rel.ts").unwrap(),
            "https://cdn.example.com/a/b/clips/rel.ts"
        );
        assert_eq!(
            resolve_url(base, "/media/root.ts").unwrap(),
            "https://cdn.example.com/media/root.ts"
        );
        assert_eq!(
            resolve_url(base, "https://other.example/abs.ts").unwrap(),
            "https://other.example/abs.ts"
        );
        assert_eq!(
            resolve_url(base, "clips/query.ts?token=abc123&n=1").unwrap(),
            "https://cdn.example.com/a/b/clips/query.ts?token=abc123&n=1"
        );
        assert_eq!(
            resolve_url(base, "//cdn.example.com/hls/x.ts").unwrap(),
            "https://cdn.example.com/hls/x.ts"
        );
    }

    #[test]
    fn root_relative_uses_origin_not_playlist_path() {
        let base = "https://cdn.example.com/vod/show/master.m3u8";
        assert_eq!(
            resolve_url(base, "/path/index.m3u8").unwrap(),
            "https://cdn.example.com/path/index.m3u8"
        );
    }
}
