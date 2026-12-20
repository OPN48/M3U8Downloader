// SPDX-License-Identifier: LicenseRef-MITNC-1.0
import Foundation
import M3U8Core

@main
struct M3U8DownloadMain {
    static func main() async {
        do {
            let parsed = try CLI.parse(Array(CommandLine.arguments.dropFirst()))
            if parsed.help || CommandLine.arguments.count == 1 {
                print(CLI.helpText)
                return
            }
            guard let urlString = parsed.url, let url = URL(string: urlString), url.scheme != nil else {
                fputs("error: missing or invalid playlist URL\n\n\(CLI.helpText)\n", stderr)
                exit(2)
            }

            let outputDir = URL(fileURLWithPath: parsed.directory, isDirectory: true)
            let options = DownloadOptions(
                playlistURL: url,
                outputDirectory: outputDir,
                outputName: parsed.name,
                workers: parsed.workers,
                headers: parsed.headers,
                timeout: parsed.timeout,
                retries: parsed.retries
            )
            let downloader = HLSDownloader(options: options) { message in
                print(message)
            }
            let result = try await downloader.run()
            print("done: \(result.mergedFile.path)")
        } catch {
            fputs("error: \(error)\n", stderr)
            exit(1)
        }
    }
}
