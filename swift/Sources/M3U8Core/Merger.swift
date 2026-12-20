// SPDX-License-Identifier: LicenseRef-MITNC-1.0
import Foundation

public enum Merger {
    public struct Result: Equatable {
        public var mergedFile: URL
        public var remuxedFile: URL?
        public var usedFFmpeg: Bool
        public var hint: String?

        public init(mergedFile: URL, remuxedFile: URL? = nil, usedFFmpeg: Bool = false, hint: String? = nil) {
            self.mergedFile = mergedFile
            self.remuxedFile = remuxedFile
            self.usedFFmpeg = usedFFmpeg
            self.hint = hint
        }
    }

    /// Concatenate files in the given order into `destination`.
    public static func concatenate(files: [URL], to destination: URL) throws {
        let fm = FileManager.default
        if fm.fileExists(atPath: destination.path) {
            try fm.removeItem(at: destination)
        }
        fm.createFile(atPath: destination.path, contents: nil)
        guard let output = FileHandle(forWritingAtPath: destination.path) else {
            throw DownloadError.mergeFailed("cannot open \(destination.path) for writing")
        }
        defer { try? output.close() }

        for file in files {
            guard fm.fileExists(atPath: file.path) else {
                throw DownloadError.mergeFailed("missing segment \(file.path)")
            }
            guard let input = FileHandle(forReadingAtPath: file.path) else {
                throw DownloadError.mergeFailed("cannot read \(file.path)")
            }
            defer { try? input.close() }
            while true {
                let chunk = try input.read(upToCount: 1024 * 1024) ?? Data()
                if chunk.isEmpty { break }
                try output.write(contentsOf: chunk)
            }
        }
    }

    public static func findFFmpeg() -> String? {
        let path = ProcessInfo.processInfo.environment["PATH"] ?? "/usr/bin:/bin:/usr/local/bin:/opt/homebrew/bin"
        for directory in path.split(separator: ":") {
            let candidate = URL(fileURLWithPath: String(directory)).appendingPathComponent("ffmpeg").path
            if FileManager.default.isExecutableFile(atPath: candidate) {
                return candidate
            }
        }
        for fallback in ["/opt/homebrew/bin/ffmpeg", "/usr/local/bin/ffmpeg", "/usr/bin/ffmpeg"] {
            if FileManager.default.isExecutableFile(atPath: fallback) {
                return fallback
            }
        }
        return nil
    }

    /// Remux `input` to `output` with stream copy. Returns false if ffmpeg is missing or fails.
    @discardableResult
    public static func remuxWithFFmpeg(input: URL, output: URL, ffmpegPath: String? = nil) -> Bool {
        guard let ffmpeg = ffmpegPath ?? findFFmpeg() else {
            return false
        }
        let process = Process()
        process.executableURL = URL(fileURLWithPath: ffmpeg)
        process.arguments = ["-y", "-loglevel", "error", "-i", input.path, "-c", "copy", output.path]
        process.standardOutput = FileHandle.nullDevice
        process.standardError = FileHandle.nullDevice
        do {
            try process.run()
            process.waitUntilExit()
            return process.terminationStatus == 0 && FileManager.default.fileExists(atPath: output.path)
        } catch {
            return false
        }
    }

    public static func merge(
        files: [URL],
        outputDirectory: URL,
        outputName: String,
        isFMP4: Bool,
        ffmpegPath: String? = nil
    ) throws -> Result {
        let mergedExt = isFMP4 ? "mp4" : "ts"
        let merged = outputDirectory.appendingPathComponent("\(outputName).\(mergedExt)")
        try concatenate(files: files, to: merged)

        let mp4 = outputDirectory.appendingPathComponent("\(outputName).mp4")
        if remuxWithFFmpeg(input: merged, output: mp4, ffmpegPath: ffmpegPath) {
            if merged.path != mp4.path {
                try? FileManager.default.removeItem(at: merged)
            }
            return Result(mergedFile: mp4, remuxedFile: mp4, usedFFmpeg: true, hint: nil)
        }

        let ffmpegAvailable = (ffmpegPath ?? findFFmpeg()) != nil
        let hint: String
        if isFMP4 {
            hint = ffmpegAvailable
                ? "ffmpeg remux failed; wrote concatenated fMP4 to \(merged.path)"
                : "ffmpeg not found; wrote concatenated fMP4 to \(merged.path)"
        } else if ffmpegAvailable {
            hint = "ffmpeg remux failed; wrote concatenated MPEG-TS to \(merged.path)"
        } else {
            hint = "ffmpeg not found; wrote concatenated MPEG-TS to \(merged.path). Install ffmpeg to remux to MP4."
        }
        return Result(mergedFile: merged, remuxedFile: nil, usedFFmpeg: false, hint: hint)
    }
}
