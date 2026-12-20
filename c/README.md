# C HLS/M3U8 downloader

Command-line VOD downloader for HLS playlists ([RFC 8216](https://www.rfc-editor.org/rfc/rfc8216)). It fetches the playlist with GET, follows master playlists by highest `BANDWIDTH`, downloads segments (optionally AES-128-CBC), and merges TS or fragmented MP4.

License: root [`LICENSE`](../LICENSE) (MITNC-1.0 / `LicenseRef-MITNC-1.0`).  
Copyright (c) cuba3. License: MITNC-1.0.

## Dependencies

- CMake 3.16+
- A C11 compiler
- libcurl
- OpenSSL (AES-128-CBC)
- pthreads

macOS (Homebrew):

```bash
brew install cmake curl openssl
```

Linux (Debian/Ubuntu example):

```bash
sudo apt-get install cmake libcurl4-openssl-dev libssl-dev build-essential
```

`ffmpeg` is optional. When it is on `PATH`, the merged file is remuxed to MP4 with stream copy.

## Build

```bash
cmake -S c -B c/build
cmake --build c/build
```

The binary is `c/build/m3u8download`.

## Run

```bash
./c/build/m3u8download -h
./c/build/m3u8download -u 'https://example.com/index.m3u8' -d downloads -n movie -w 5
```

| Flag | Meaning |
|------|---------|
| `-u URL` | Playlist URL |
| `-d DIR` | Output directory (default `downloads`) |
| `-n NAME` | Output basename (default `new`) |
| `-w N` | Download threads (default `5`) |
| `-H HEADER` | Extra HTTP header, repeatable |
| `--timeout SEC` | HTTP timeout seconds (default `30`) |
| `--retries N` | Retries after the first attempt (default `5`) |
| `-h` | Help |

A bare URL is also accepted as the first positional argument.

Completed segment files under `DIR/segments/` are skipped on rerun. Index-prefixed names keep query-string or duplicate basenames from colliding.

If the playlist has no `#EXT-X-ENDLIST`, the current snapshot is downloaded and a warning is printed. `METHOD=SAMPLE-AES` is rejected.

## Tests

Parser, crypto, and merge tests do not use the network. Shared fixtures in `testdata/` are loaded when present.

```bash
cmake -S c -B c/build
cmake --build c/build
ctest --test-dir c/build --output-on-failure
```
