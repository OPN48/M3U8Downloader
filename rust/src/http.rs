use std::fs;
use std::path::Path;
use std::time::Duration;

use reqwest::blocking::Client;
use reqwest::header::{HeaderMap, HeaderName, HeaderValue, RANGE, USER_AGENT};
use url::Url;

use crate::error::{Error, Result};
use crate::playlist::ByteRange;

const USER_AGENT_VALUE: &str = "m3u8downloader/0.1 (HLS CLI)";

#[derive(Clone)]
pub struct HttpOptions {
    pub timeout: Duration,
    pub retries: u32,
    pub headers: Vec<(String, String)>,
}

pub fn build_client(timeout: Duration) -> Result<Client> {
    Client::builder()
        .timeout(timeout)
        .connect_timeout(timeout)
        .redirect(reqwest::redirect::Policy::limited(10))
        .build()
        .map_err(|e| Error::Http {
            url: String::new(),
            message: e.to_string(),
        })
}

pub fn fetch_text(client: &Client, url: &str, opts: &HttpOptions) -> Result<String> {
    let bytes = fetch_bytes(client, url, opts, None)?;
    String::from_utf8(bytes).map_err(|e| Error::Http {
        url: url.to_string(),
        message: format!("playlist is not valid UTF-8: {e}"),
    })
}

pub fn fetch_bytes(
    client: &Client,
    url: &str,
    opts: &HttpOptions,
    range: Option<&ByteRange>,
) -> Result<Vec<u8>> {
    let mut last_err = None;
    let attempts = opts.retries.saturating_add(1);
    for attempt in 0..attempts {
        match fetch_bytes_once(client, url, opts, range) {
            Ok(bytes) => return Ok(bytes),
            Err(err) => {
                last_err = Some(err);
                if attempt + 1 < attempts {
                    let backoff = Duration::from_millis(300 * (attempt as u64 + 1));
                    std::thread::sleep(backoff);
                }
            }
        }
    }
    Err(last_err.unwrap_or_else(|| Error::Http {
        url: url.to_string(),
        message: "request failed".into(),
    }))
}

fn fetch_bytes_once(
    client: &Client,
    url: &str,
    opts: &HttpOptions,
    range: Option<&ByteRange>,
) -> Result<Vec<u8>> {
    if let Some(path) = file_path_from_url(url) {
        return read_local(&path, url, range);
    }

    let mut headers = HeaderMap::new();
    headers.insert(USER_AGENT, HeaderValue::from_static(USER_AGENT_VALUE));
    for (name, value) in &opts.headers {
        let header_name = HeaderName::from_bytes(name.as_bytes()).map_err(|e| Error::Http {
            url: url.to_string(),
            message: format!("invalid header name {name}: {e}"),
        })?;
        let header_value = HeaderValue::from_str(value).map_err(|e| Error::Http {
            url: url.to_string(),
            message: format!("invalid header value for {name}: {e}"),
        })?;
        headers.insert(header_name, header_value);
    }
    if let Some(range) = range {
        let end = range
            .offset
            .checked_add(range.length)
            .and_then(|v| v.checked_sub(1))
            .ok_or_else(|| Error::Http {
                url: url.to_string(),
                message: "invalid byte range".into(),
            })?;
        let value = format!("bytes={}-{}", range.offset, end);
        headers.insert(
            RANGE,
            HeaderValue::from_str(&value).map_err(|e| Error::Http {
                url: url.to_string(),
                message: e.to_string(),
            })?,
        );
    }

    let response = client
        .get(url)
        .headers(headers)
        .send()
        .map_err(|e| Error::Http {
            url: url.to_string(),
            message: e.to_string(),
        })?;
    let status = response.status();
    if !(status.is_success() || status.as_u16() == 206) {
        return Err(Error::Http {
            url: url.to_string(),
            message: format!("HTTP {status}"),
        });
    }
    let bytes = response.bytes().map_err(|e| Error::Http {
        url: url.to_string(),
        message: e.to_string(),
    })?;
    if let Some(range) = range {
        if bytes.len() as u64 != range.length && status.as_u16() != 206 {
            // Some servers ignore Range and return the whole object.
            if (bytes.len() as u64) >= range.offset + range.length {
                let start = range.offset as usize;
                let end = start + range.length as usize;
                return Ok(bytes[start..end].to_vec());
            }
        }
        if status.as_u16() == 200 && (bytes.len() as u64) >= range.offset + range.length {
            let start = range.offset as usize;
            let end = start + range.length as usize;
            return Ok(bytes[start..end].to_vec());
        }
    }
    Ok(bytes.to_vec())
}

fn file_path_from_url(url: &str) -> Option<std::path::PathBuf> {
    if let Ok(parsed) = Url::parse(url) {
        if parsed.scheme() == "file" {
            return parsed.to_file_path().ok();
        }
        return None;
    }
    let path = Path::new(url);
    if path.exists() {
        Some(path.to_path_buf())
    } else {
        None
    }
}

fn read_local(path: &Path, url: &str, range: Option<&ByteRange>) -> Result<Vec<u8>> {
    let data = fs::read(path).map_err(|e| Error::Http {
        url: url.to_string(),
        message: format!("cannot read {}: {e}", path.display()),
    })?;
    if let Some(range) = range {
        let start = range.offset as usize;
        let end = start.saturating_add(range.length as usize);
        if end > data.len() {
            return Err(Error::Http {
                url: url.to_string(),
                message: format!(
                    "byte range {}-{} exceeds file size {}",
                    range.offset,
                    range.offset + range.length,
                    data.len()
                ),
            });
        }
        Ok(data[start..end].to_vec())
    } else {
        Ok(data)
    }
}

pub fn parse_header_arg(raw: &str) -> Result<(String, String)> {
    let raw = raw.trim();
    let (name, value) = raw
        .split_once(':')
        .ok_or_else(|| Error::Message(format!("header must be 'Name: Value', got {raw}")))?;
    let name = name.trim();
    let value = value.trim();
    if name.is_empty() {
        return Err(Error::Message(format!("empty header name in {raw}")));
    }
    Ok((name.to_string(), value.to_string()))
}
