# M3U8Downloader — Kotlin/JVM CLI

Standalone Kotlin command-line HLS/M3U8 downloader. This is a JVM application, not the Android library under `android/`.

License: [MITNC-1.0](../LICENSE) (`LicenseRef-MITNC-1.0`). Copyright (c) cuba3.

## Requirements

- JDK 11 or newer (developed with JDK 17)
- Gradle 8.x via the included wrapper (Gradle 8.13), or a local `gradle` install
- Optional: `ffmpeg` on `PATH` to remux MPEG-TS output to MP4

## Build and run

From the repository root:

```bash
./kotlin/gradlew -p kotlin test
./kotlin/gradlew -p kotlin run --args='-h'
./kotlin/gradlew -p kotlin run --args='-u https://example.com/index.m3u8 -d downloads -n movie'
```

From this directory:

```bash
./gradlew test
./gradlew run --args='-h'
./gradlew run --args='-u https://example.com/index.m3u8 -w 5'
```

If the wrapper is missing:

```bash
gradle -p kotlin test
gradle -p kotlin run --args='-h'
```

Install a distribution:

```bash
./gradlew installDist
./build/install/m3u8downloader-kotlin/bin/m3u8downloader-kotlin -h
```

## CLI

```
-u, --url <url>         Playlist URL (required unless -h)
-d, --dir <dir>         Output directory (default: downloads)
-n, --name <name>       Output basename (default: output)
-w, --workers <n>       Parallel download threads (default: 5)
-H, --header <h>        Extra HTTP header, repeatable: "Name: Value"
    --timeout <sec>     HTTP timeout in seconds (default: 30)
    --retries <n>       Retry count after the first attempt (default: 3)
-h, --help              Show help
```

Example:

```bash
./gradlew run --args='-u https://example.com/vod/index.m3u8 -d ./downloads -n episode1 -w 5 -H "Referer: https://example.com/" --timeout 30 --retries 3'
```

## HLS behavior (RFC 8216)

- GET master and media playlists over HTTP(S) with `java.net.http.HttpClient`
- Master playlist: follow `EXT-X-STREAM-INF` and pick the highest `BANDWIDTH`
- URI resolution: absolute `http(s)`, scheme-relative `//`, root `/`, relative paths; query strings kept
- Media tags: `EXTINF`, `EXT-X-MEDIA-SEQUENCE`, `EXT-X-ENDLIST`
- Playlists without `EXT-X-ENDLIST` are treated as a live snapshot and a warning is printed
- `EXT-X-KEY` `METHOD=AES-128`: 16-byte key, IV from the `IV` attribute or the segment media sequence as a 128-bit big-endian integer, AES-128-CBC, PKCS7 unpadding (`javax.crypto`)
- Key rotation and `METHOD=NONE` are honored
- `METHOD=SAMPLE-AES` is rejected
- `EXT-X-MAP` initialization segments for fMP4
- `EXT-X-BYTERANGE` uses HTTP `Range` requests; omitted offsets continue the previous sub-range of the same URI
- Default 5 worker threads, retries, skip of already completed segment files
- Segment files use unique index-prefixed names so duplicate URIs stay ordered
- Merge: concatenate TS, or init + fMP4 fragments; optional ffmpeg remux

## Tests

Parser, AES-128, merge, and CLI tests do not use the network. Shared fixtures live in [`../testdata`](../testdata).

```bash
./gradlew test
```

## Layout

```
kotlin/
  build.gradle.kts
  settings.gradle.kts
  src/main/kotlin/m3u8downloader/   # CLI, parser, crypto, download, merge
  src/test/kotlin/m3u8downloader/   # unit tests
```
