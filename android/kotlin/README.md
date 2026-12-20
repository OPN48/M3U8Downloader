# Android Kotlin library

This directory is the legacy Android Kotlin library: a Kotlin project that downloads HLS streams with [okdownload](https://github.com/lingochamp/okdownload).

The `app` module is a demo client. The `m3u8downloader` module is the library.

Package names: the demo application uses `demo.app`; the library uses `m3u8downloader`. Android requires the application package to contain a dot, so the demo package is `demo.app` rather than the single segment `demo`.

This project uses Android Gradle Plugin 3.5.1 and Gradle 5.4.1, so command-line builds need JDK 8.

## Capabilities

- Parses master and media playlists, follows nested masters, and picks the variant with the highest `BANDWIDTH`.
- Resolves absolute `http(s)` URLs, protocol-relative `//` URLs, root-relative `/` paths, and relative URIs. Query strings and `host:port` are preserved.
- Reads `EXTINF`, `EXT-X-MEDIA-SEQUENCE`, `EXT-X-ENDLIST`, `EXT-X-KEY`, `EXT-X-MAP`, and `EXT-X-BYTERANGE`.
- Detects `.m3u8` URLs by path, including URLs that carry a query string.
- Decrypts `METHOD=AES-128` segments (explicit IV or media-sequence IV, key rotation, `METHOD=NONE`). `SAMPLE-AES` fails the task with a clear error.
- Retries playlist and key fetches, downloads segments with okdownload, then concatenates the stored segments into a single file in the download folder. `localPlaylist.m3u8` is kept for local playback of the parts.

The demo `MainActivity` still uses the same pause / resume / progress API (`FileDownloader`, `VideoDownloadEntity`).

## Open in Android Studio

1. Open Android Studio.
2. Choose **Open** and select this `android/kotlin` directory (the folder that contains `settings.gradle`).
3. Let Gradle sync, then run the `app` configuration on a device or emulator.

From a terminal:

```bash
cd android/kotlin
./gradlew :app:assembleDebug
./gradlew :m3u8downloader:testDebugUnitTest
```

Parser unit tests live in `m3u8downloader/src/test` and use the shared fixtures in the repository `testdata/` directory.

## License

The root [LICENSE](../../LICENSE) applies to this project (MITNC-1.0). Copyright (c) cuba3. See [NOTICE](../../NOTICE).

The legacy Android Java sources under `android/java/` retain Copyright (c) 2019-2020 许清泉 (xuqingquan).
