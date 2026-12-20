# M3U8Downloader Java CLI

Standalone Java command-line HLS/M3U8 downloader. It fetches playlists, follows master variants, downloads segments (with AES-128 decryption), and merges the result. This module does not use Android or Aria.

Copyright (c) cuba3. License: MITNC-1.0.

## Requirements

- Java 11 or newer
- Maven 3.6+
- Optional: `ffmpeg` on `PATH` for remuxing the merged file to MP4

## Build

From the repository root:

```bash
mvn -f java/pom.xml package
```

This writes `java/target/m3u8-downloader-1.0.0.jar`.

## Run

`--help` prints usage and exits without any network request.

Maven:

```bash
mvn -q -f java/pom.xml exec:java
mvn -q -f java/pom.xml exec:java -Dexec.args="--help"
mvn -q -f java/pom.xml exec:java -Dexec.args="-u https://example.com/index.m3u8 -d downloads -n movie -w 5"
```

Packaged jar:

```bash
java -jar java/target/m3u8-downloader-1.0.0.jar --help
java -jar java/target/m3u8-downloader-1.0.0.jar -u https://example.com/index.m3u8 -d downloads -n movie
```

### Options

| Flag | Meaning | Default |
|------|---------|---------|
| `-u`, `--url` | Playlist URL | required |
| `-d`, `--dir` | Output directory | `downloads` |
| `-n`, `--name` | Output name without extension | derived from the URL |
| `-w`, `--threads` | Concurrent segment downloads | `5` |
| `-H`, `--header` | Extra HTTP header, repeatable (`Name: Value`) | none |
| `--timeout` | HTTP timeout in seconds | `30` |
| `--retries` | Retries after the first attempt | `3` |
| `-h`, `--help` | Show help | |

A bare URL is also accepted: `... -u` may be omitted when the first non-option argument is `http://` or `https://`.

## HLS behavior

- Master playlist: highest `BANDWIDTH` variant, including nested masters
- URI resolution: absolute, protocol-relative `//`, root-relative `/`, relative; query strings kept
- Media playlist: `EXTINF`, `EXT-X-MEDIA-SEQUENCE`, `EXT-X-ENDLIST` (missing ENDLIST: warning + snapshot), `EXT-X-KEY`, `EXT-X-MAP`, `EXT-X-BYTERANGE`
- AES-128-CBC with a 16-byte key; IV attribute or media sequence as 16-byte big-endian; PKCS7 unpad; key rotation; `METHOD=NONE`
- `SAMPLE-AES` is rejected
- Range requests for byte-range segments; MAP initialization sections are downloaded
- Existing completed segment files are skipped
- TS segments are concatenated in order; fMP4 output is init + fragments
- If `ffmpeg` is available, the merged file is remuxed to MP4

## Tests

No live network is required. Parser tests load `testdata/*.m3u8` from the repository root when that directory exists.

```bash
mvn -f java/pom.xml test
```

## License

This module is licensed under **MITNC-1.0** (`LicenseRef-MITNC-1.0`). See the repository root [`LICENSE`](../LICENSE) file. Do not treat this README as a substitute for that license text.
