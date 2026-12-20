# Android Java library

This directory is the Android Java M3U8Downloader project: a Java library that downloads HLS streams with [Aria](https://github.com/AriaLyy/Aria) 3.7.10.

The `app` module is a demo client. The `m3u8downloader` module is the library.

Package names: the demo application uses `demo.app`; the library uses `m3u8downloader`. Android requires the application package to contain a dot, so the demo package is `demo.app` rather than the single segment `demo`.

## Capabilities

- Downloads HLS VOD playlists and ordinary HTTP files.
- Resolves segment and variant URIs: absolute `http`/`https`, scheme-relative `//`, root-relative `/`, relative paths, query strings, and `host:port` origins.
- Inspects master playlists and selects the variant with the highest `BANDWIDTH`. The wrapper then hands that media playlist to Aria. Aria 3.7.10 would otherwise take the first `EXT-X-STREAM-INF` entry when no bandwidth is set.
- AES-128: Aria downloads the key file but does not decrypt segments. After each segment completes, the library decrypts with AES-128-CBC and PKCS7 using RFC 8216 IV rules (`IV` attribute, otherwise the media sequence number as a 128-bit big-endian integer). Keys are fetched by the wrapper when needed. Key rotation and `METHOD=NONE` are supported.
- `METHOD=SAMPLE-AES` is rejected with a download error.
- Failed Aria tasks surface `ERROR`. Aria retries (`setReTryNum(3)`), and the demo retry action resumes or restarts the task.
- Completed TS / fMP4 segments are concatenated into one output file. `EXT-X-MAP` initialization segments are downloaded and prepended.
- Byte-range playlists are downloaded by the wrapper with HTTP `Range` requests, because Aria 3.7.10 does not parse `EXT-X-BYTERANGE`.
- Download files live under `ExternalStorage/m3u8Downloader/<md5(url)>/`.

Live playlists without `#EXT-X-ENDLIST` are parsed as live; the downloader fetches the snapshot of segments currently listed and does not refresh the playlist.

## Open in Android Studio

1. Open Android Studio.
2. Choose **Open** and select this `android/java` directory (the folder that contains `settings.gradle`).
3. Let Gradle sync, then run the `app` configuration on a device or emulator.

From a terminal:

```bash
cd android/java
./gradlew :app:assembleDebug
./gradlew :m3u8downloader:testDebugUnitTest
```

The Gradle wrapper matches the talkchi Android project: Gradle 8.12 from the Tencent mirror, AGP 8.7.3. Dependencies resolve from Google, Maven Central, JitPack, and Aliyun public.

## License

The original Android Java sources in this directory remain Copyright (c) 2019-2020 许清泉 (xuqingquan). Subsequent work is Copyright (c) cuba3.

The root [LICENSE](../../LICENSE) applies to this project (MITNC-1.0). See also [NOTICE](../../NOTICE).
