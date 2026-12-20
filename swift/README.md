# Swift HLS/M3U8 downloader

Command-line HLS downloader written in Swift. It fetches playlists with `URLSession`, decrypts AES-128-CBC with CommonCrypto, and merges MPEG-TS or fMP4 segments.

License: **MITNC-1.0** (`LicenseRef-MITNC-1.0`). See the repository root [`LICENSE`](../LICENSE).

Copyright (c) cuba3. License: MITNC-1.0.

## Requirements

- macOS 12 or later
- Swift 5.9+ / Xcode command-line tools (`swift`, `swiftc`)
- Optional: `ffmpeg` on `PATH` to remux the merged file to MP4

If `swift` on `PATH` is an unrelated tool, invoke Apple’s toolchain explicitly:

```bash
/usr/bin/swift --version
```

Linux builds are optional and need a CommonCrypto-compatible AES implementation; this package targets macOS.

## Build and test

From the repository root:

```bash
/usr/bin/swift build --package-path swift
/usr/bin/swift test --package-path swift
/usr/bin/swift run --package-path swift m3u8download -h
```

Release binary:

```bash
/usr/bin/swift build --package-path swift -c release
./swift/.build/release/m3u8download -h
```

## Usage

```bash
/usr/bin/swift run --package-path swift m3u8download -u 'https://example.com/index.m3u8'
/usr/bin/swift run --package-path swift m3u8download -u 'https://example.com/index.m3u8' -d downloads -n movie -w 5
```

| Flag | Meaning | Default |
|------|---------|---------|
| `-u` | Playlist URL | required |
| `-d` | Output directory | `downloads` |
| `-n` | Output basename (no extension) | `new` |
| `-w` | Concurrent downloads | `5` |
| `-H` | Extra HTTP header (`Name: Value`), repeatable | none |
| `--timeout` | Request timeout in seconds | `30` |
| `--retries` | Retries after the first attempt | `5` |
| `-h` | Help | |

A bare URL is also accepted: `m3u8download 'https://example.com/index.m3u8'`.

## HLS behavior (RFC 8216)

- `GET` master or media playlists (never `POST`)
- Master playlist: follow nested masters and pick the highest `BANDWIDTH` variant
- Resolve absolute, protocol-relative `//`, root-relative `/`, and relative URIs; keep query strings
- Parse `EXTINF`, `EXT-X-MEDIA-SEQUENCE`, `EXT-X-ENDLIST` (warn and download the current snapshot if missing)
- `EXT-X-KEY`: `METHOD=NONE` and `METHOD=AES-128`; 16-byte key; IV attribute or media-sequence IV; PKCS7 unpad; key rotation
- `METHOD=SAMPLE-AES` fails with a clear error
- `EXT-X-MAP` initialization segments and `EXT-X-BYTERANGE` (`Range` requests)
- Skip segment files that already exist and are non-empty
- Index-prefixed filenames so duplicate basenames cannot collide
- Merge: concatenate TS, or MAP init + fMP4 fragments; remux with ffmpeg when present

## Layout

```
swift/
  Package.swift
  README.md
  Sources/M3U8Core/     parser, crypto, HTTP, download, merge
  Sources/m3u8download/ CLI entry
  Tests/M3U8CoreTests/  parser / crypto / merge tests (no network)
```

Parser tests load shared fixtures from `../testdata` when that directory is present.
