# Python HLS/M3U8 Downloader

Python 3 downloader for HLS (HTTP Live Streaming) playlists. It fetches a media or master M3U8 with GET, downloads segments concurrently, decrypts AES-128, and merges the result.

The repository license is **MITNC-1.0**. See the root [`LICENSE`](../LICENSE) file.

Copyright (c) cuba3. License: MITNC-1.0.

## Install

```bash
cd python
python3 -m pip install -r requirements.txt
```

Optional packaging metadata lives in `pyproject.toml` (`license = "LicenseRef-MITNC-1.0"`). The license text is the repository root `LICENSE`.

Runtime dependencies: `requests`, `pycryptodome`. If either package is missing, the CLI exits with an `ImportError` and install instructions.

`ffmpeg` on `PATH` is optional. When it is present and `-t mp4` (the default), the merged file is remuxed to MP4. Otherwise the downloader writes a concatenated `.ts` (MPEG-TS) or `.mp4` (fMP4) file and prints a hint.

## Usage

Legacy-compatible entry point:

```bash
python3 pyM3u8Download.py -u "https://example.com/path/index.m3u8"
python3 pyM3u8Download.py "https://example.com/path/index.m3u8"
python3 pyM3u8Download.py -h
```

Module entry point:

```bash
python3 -m m3u8_downloader -u "https://example.com/path/index.m3u8"
```

### Flags

| Flag | Meaning | Default |
| --- | --- | --- |
| `-u` / `--url` | Playlist URL | (required) |
| `-d` / `--dlpath` | Output folder | `downloads` |
| `-t` / `--type` | Output type (`mp4` remuxes when ffmpeg exists) | `mp4` |
| `-n` / `--name` | Output basename | `new` |
| `-w` / `--threads` | Concurrent segment downloads | `5` |
| `-H` / `--header` | HTTP header `Name: Value` (repeatable) | none |
| `--timeout` | HTTP timeout in seconds | `30` |
| `--retries` | Retries after the first attempt | `5` |
| `-h` | Help | |

A bare URL as the first argument is accepted, matching the original script.

Example with headers:

```bash
python3 pyM3u8Download.py \
  -u "https://example.com/index.m3u8" \
  -d downloads \
  -n episode1 \
  -w 8 \
  -H "Referer: https://example.com/" \
  -H "User-Agent: MyClient/1.0"
```

Segment files are stored under `<dlpath>/segments/` with an index prefix so duplicate basenames and query strings cannot collide. Re-running the same command skips segment files that already exist.

## HLS behavior

- Playlists and keys are fetched with HTTP GET.
- Master playlists (`EXT-X-STREAM-INF`) select the highest `BANDWIDTH` variant, including nested masters.
- Relative, root-relative, protocol-relative, and absolute URLs are resolved; query strings on the referenced URL are kept.
- Media tags: `EXTINF`, `EXT-X-MEDIA-SEQUENCE`, `EXT-X-ENDLIST`, `EXT-X-KEY`, `EXT-X-MAP`, `EXT-X-BYTERANGE`, `EXT-X-DISCONTINUITY`.
- If `EXT-X-ENDLIST` is absent, the current snapshot is downloaded and a warning is printed.
- `EXT-X-KEY` `METHOD=NONE` and `AES-128` are supported. `SAMPLE-AES` raises an error.
- AES-128 uses CBC and PKCS7 padding. The IV comes from the `IV` attribute when present; otherwise it is the Media Sequence Number as a 16-byte big-endian integer. Keys may rotate between segments.
- `EXT-X-BYTERANGE` uses an HTTP `Range` header.
- MPEG-TS segments are concatenated in playlist order. fMP4 output is the initialization segment (`EXT-X-MAP`) followed by fragments.

## Tests

From `python/`:

```bash
python3 -m pytest
python3 -m unittest discover -s tests -v
python3 pyM3u8Download.py -h
```

Unit tests are self-contained and do not need the network. If `testdata/*.m3u8` exists at the repository root, parser tests also load those fixtures.
