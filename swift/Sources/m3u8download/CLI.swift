// SPDX-License-Identifier: LicenseRef-MITNC-1.0
import Foundation
import M3U8Core

enum CLIError: Error, CustomStringConvertible {
    case message(String)

    var description: String {
        switch self {
        case .message(let text):
            return text
        }
    }
}

struct CLIOptions {
    var url: String?
    var directory: String = "downloads"
    var name: String = "new"
    var workers: Int = 5
    var headers: [String: String] = [:]
    var timeout: TimeInterval = 30
    var retries: Int = 5
    var help: Bool = false
}

enum CLI {
    static let helpText = """
    m3u8download — HLS/M3U8 downloader

    Usage:
      m3u8download -u <url> [options]
      m3u8download <url> [options]
      swift run --package-path swift m3u8download -h

    Options:
      -u <url>          Playlist URL (master or media)
      -d <dir>          Output directory (default: downloads)
      -n <name>         Output basename without extension (default: new)
      -w <n>            Concurrent segment downloads (default: 5)
      -H <header>       Extra HTTP header, repeatable (Name: Value)
      --timeout <sec>   Request timeout in seconds (default: 30)
      --retries <n>     Retry count after the first attempt (default: 5)
      -h, --help        Show this help

    Behavior:
      GET playlists, pick the highest BANDWIDTH variant, resolve relative URLs,
      decrypt AES-128-CBC (IV attribute or media-sequence IV, PKCS7), honor
      METHOD=NONE and key rotation, download EXT-X-MAP / EXT-X-BYTERANGE,
      skip completed segments, then merge TS or fMP4. ffmpeg remux is used
      when available.

    License: MITNC-1.0 / LicenseRef-MITNC-1.0 (see repository LICENSE)
    Copyright (c) cuba3
    """

    static func parse(_ arguments: [String]) throws -> CLIOptions {
        var options = CLIOptions()
        var i = 0
        let args = arguments

        func requireValue(_ flag: String) throws -> String {
            let next = i + 1
            guard next < args.count else {
                throw CLIError.message("missing value for \(flag)")
            }
            i = next
            return args[next]
        }

        while i < args.count {
            let arg = args[i]
            if arg == "-h" || arg == "--help" {
                options.help = true
            } else if arg == "-u" || arg == "--url" {
                options.url = try requireValue(arg)
            } else if arg.hasPrefix("--url=") {
                options.url = String(arg.dropFirst("--url=".count))
            } else if arg == "-d" || arg == "--dir" {
                options.directory = try requireValue(arg)
            } else if arg.hasPrefix("--dir=") {
                options.directory = String(arg.dropFirst("--dir=".count))
            } else if arg == "-n" || arg == "--name" {
                options.name = try requireValue(arg)
            } else if arg.hasPrefix("--name=") {
                options.name = String(arg.dropFirst("--name=".count))
            } else if arg == "-w" || arg == "--workers" {
                let raw = try requireValue(arg)
                guard let value = Int(raw), value > 0 else {
                    throw CLIError.message("invalid worker count: \(raw)")
                }
                options.workers = value
            } else if arg == "-H" || arg == "--header" {
                let raw = try requireValue(arg)
                try addHeader(raw, to: &options)
            } else if arg.hasPrefix("-H") && arg.count > 2 && !arg.hasPrefix("-H-") {
                try addHeader(String(arg.dropFirst(2)), to: &options)
            } else if arg == "--timeout" {
                let raw = try requireValue(arg)
                guard let value = Double(raw), value > 0 else {
                    throw CLIError.message("invalid timeout: \(raw)")
                }
                options.timeout = value
            } else if arg.hasPrefix("--timeout=") {
                let raw = String(arg.dropFirst("--timeout=".count))
                guard let value = Double(raw), value > 0 else {
                    throw CLIError.message("invalid timeout: \(raw)")
                }
                options.timeout = value
            } else if arg == "--retries" {
                let raw = try requireValue(arg)
                guard let value = Int(raw), value >= 0 else {
                    throw CLIError.message("invalid retries: \(raw)")
                }
                options.retries = value
            } else if arg.hasPrefix("--retries=") {
                let raw = String(arg.dropFirst("--retries=".count))
                guard let value = Int(raw), value >= 0 else {
                    throw CLIError.message("invalid retries: \(raw)")
                }
                options.retries = value
            } else if arg.hasPrefix("-") {
                throw CLIError.message("unknown option: \(arg)")
            } else if options.url == nil {
                options.url = arg
            } else {
                throw CLIError.message("unexpected argument: \(arg)")
            }
            i += 1
        }
        return options
    }

    static func addHeader(_ raw: String, to options: inout CLIOptions) throws {
        let trimmed = raw.trimmingCharacters(in: .whitespaces)
        guard let colon = trimmed.firstIndex(of: ":") else {
            throw CLIError.message("header must be in 'Name: Value' form: \(raw)")
        }
        let name = String(trimmed[..<colon]).trimmingCharacters(in: .whitespaces)
        let value = String(trimmed[trimmed.index(after: colon)...]).trimmingCharacters(in: .whitespaces)
        guard !name.isEmpty else {
            throw CLIError.message("header name is empty: \(raw)")
        }
        options.headers[name] = value
    }
}
