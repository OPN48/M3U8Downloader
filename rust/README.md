# Rust HLS/M3U8 downloader

Command-line HLS downloader written in Rust. It fetches a master or media playlist (RFC 8216), downloads segments, decrypts AES-128-CBC when needed, and merges the result.

License: MITNC-1.0 (`LicenseRef-MITNC-1.0`). See the repository [`LICENSE`](../LICENSE).

Copyright (c) cuba3. License: MITNC-1.0.

## Requirements

- Rust 1.70+ (`rustc` / `cargo`)
- Optional: `ffmpeg` on `PATH` to remux the concatenated file to MP4

## Build

From the repository root:

```bash
cargo build --release --manifest-path rust/Cargo.toml
```

The binary is `rust/target/release/m3u8downloader`.

## Run

```bash
cargo run --manifest-path rust/Cargo.toml -- -h

cargo run --manifest-path rust/Cargo.toml -- \
  -u "https://example.com/path/index.m3u8" \
  -d downloads \
  -n video \
  -w 5 \
  -H "Referer: https://example.com/" \
  --timeout 30 \
  --retries 5
```

Or after a release build:

```bash
./rust/target/release/m3u8downloader -u ./playlist.m3u8 -d downloads -n video
```

`-u` accepts `http://`, `https://`, `file://`, or an existing local playlist path.

## CLI

| Flag | Meaning | Default |
|------|---------|---------|
| `-u`, `--url` | Playlist URL | required |
| `-d`, `--dir` | Download directory | `downloads` |
| `-n`, `--name` | Output name | `new` |
| `-w`, `--threads` | Concurrent downloads | `5` |
| `-H`, `--header` | Extra HTTP header (`Name: Value`), repeatable | none |
| `--timeout` | HTTP timeout in seconds | `30` |
| `--retries` | Retries per request | `5` |
| `-h`, `--help` | Show help | |

## Behavior

- Master playlist: follow nested masters and pick the variant with the highest `BANDWIDTH`.
- Resolve relative, root-relative (`/…`), scheme-relative (`//…`), and absolute segment URLs; keep query strings.
- Parse `EXTINF`, `EXT-X-MEDIA-SEQUENCE`, `EXT-X-ENDLIST` (warn and download the current snapshot if missing), `EXT-X-KEY`, `EXT-X-MAP`, and `EXT-X-BYTERANGE`.
- AES-128-CBC: 16-byte key; IV from the `IV` attribute or the media sequence as a 16-byte big-endian integer; PKCS#7 unpad; key rotation; `METHOD=NONE`.
- `SAMPLE-AES` is rejected.
- Skip segment files that already exist and are non-empty. Filenames are index-prefixed (`00000_seg0.ts`).
- Merge TS in playlist order. For fMP4, write the `EXT-X-MAP` init section before the fragments. If `ffmpeg` is available, remux to MP4.

## Tests

No network is required:

```bash
cargo test --manifest-path rust/Cargo.toml
```

Parser tests load `../testdata/*.m3u8` when those fixtures are present.
