# M3U8Downloader

M3U8Downloader 下载 HLS / M3U8 点播内容：解析播放列表、跟随主列表跳转、下载分片、在需要时解密，并合并为单个文件。Android 库在对应实现已支持时，也可下载 MP4 等普通文件。

各语言的依赖、测试与实现细节见对应目录的 README。原始仓库：https://github.com/OPN48/M3U8Downloader

## M3U8 结构

- **媒体播放列表**：用 `#EXTINF` 标注分片时长，下一行是分片 URI。
- **主播放列表**：用 `#EXT-X-STREAM-INF` 列出多个码率变体；本仓库实现选择 `BANDWIDTH` 最高的一项。
- **URI**：分片与子列表可以是相对路径、根路径（以 `/` 开头）或绝对 URL。
- **加密**：`#EXT-X-KEY` 且 `METHOD=AES-128` 时，分片需按密钥解密。
- **fMP4**：`#EXT-X-MAP` 给出初始化段，合并时写在后续分片之前。

## 目录

| 路径 | 说明 |
| --- | --- |
| `android/kotlin` | 旧版 Android Kotlin 库 |
| `android/java` | 旧版 Android Java 库 |
| `python` | 独立 Python 命令行工具 |
| `java` | 独立 Java 命令行工具 |
| `kotlin` | 独立 Kotlin/JVM 命令行工具 |
| `swift` | 独立 Swift 命令行工具 |
| `rust` | 独立 Rust 命令行工具 |
| `c` | 独立 C 命令行工具 |
| `testdata` | 各语言共用的播放列表测试夹具 |

仓库根目录的 `art/` 存放演示截图。完整可打开的 Android 工程在 `android/kotlin` 与 `android/java`。

## 使用

从仓库根目录执行。把 `URL` 换成实际播放列表地址。

| 实现 | 命令 |
| --- | --- |
| Python | `cd python && python3 pyM3u8Download.py -u URL` |
| Java | `mvn -f java/pom.xml package && java -jar java/target/m3u8-downloader-1.0.0.jar -u URL` |
| Kotlin CLI | `./kotlin/gradlew -p kotlin run --args='-u URL'`（需要 JDK 11 或更新版本） |
| Swift | `/usr/bin/swift run --package-path swift m3u8download -u URL`（本机 `PATH` 中的 `swift` 可能指向其他工具） |
| Rust | `cargo run --manifest-path rust/Cargo.toml -- -u URL` |
| C | `cmake -S c -B c/build && cmake --build c/build && ./c/build/m3u8download -u URL` |
| Android | 用 Android Studio 打开 `android/kotlin` 或 `android/java` |

Python 首次使用前安装依赖：`cd python && python3 -m pip install -r requirements.txt`。Java 需要 Maven；C 需要 CMake、libcurl 与 OpenSSL。其余依赖见各目录 README。

## 命令行参数

各独立 CLI 共用这些参数：

| 参数 | 含义 |
| --- | --- |
| `-u` | 播放列表 URL |
| `-d` | 输出目录 |
| `-n` | 输出文件名（不含扩展名） |
| `-w` | 并发下载数 |
| `-H` | 额外 HTTP 头，可重复 |
| `--timeout` | HTTP 超时（秒） |
| `--retries` | 首次尝试之后的重试次数 |
| `-h` | 帮助 |

默认值与各实现的额外参数见对应目录 README。

## 许可证

本仓库采用 **MITNC-1.0**（SPDX：`LicenseRef-MITNC-1.0`），源码可用。完整条款见 [LICENSE](LICENSE)。GitHub 可能将其显示为 Other。

Copyright (c) cuba3

原始 Android Java 源码的版权归属见 [NOTICE](NOTICE)。
