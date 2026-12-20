// SPDX-License-Identifier: LicenseRef-MITNC-1.0
import Foundation

public enum PlaylistParser {
    public static func parse(_ text: String) throws -> ParsedPlaylist {
        let lines = normalize(text)
        guard lines.contains(where: { $0.hasPrefix("#EXTM3U") }) else {
            throw PlaylistError.notPlaylist
        }

        if lines.contains(where: { $0.hasPrefix("#EXT-X-STREAM-INF:") }) {
            return .master(try parseMaster(lines))
        }
        return .media(try parseMedia(lines))
    }

    public static func parseMaster(_ text: String) throws -> MasterPlaylist {
        switch try parse(text) {
        case .master(let master):
            return master
        case .media:
            throw PlaylistError.emptyMaster
        }
    }

    public static func parseMedia(_ text: String) throws -> MediaPlaylist {
        switch try parse(text) {
        case .media(let media):
            return media
        case .master:
            throw PlaylistError.notPlaylist
        }
    }

    static func parseAttributes(_ input: String) -> [String: String] {
        var result: [String: String] = [:]
        var i = input.startIndex
        let end = input.endIndex

        func skipSpaces() {
            while i < end && input[i].isWhitespace {
                i = input.index(after: i)
            }
        }

        while i < end {
            skipSpaces()
            if i >= end { break }

            let keyStart = i
            while i < end && input[i] != "=" && input[i] != "," {
                i = input.index(after: i)
            }
            let key = String(input[keyStart..<i]).trimmingCharacters(in: .whitespaces).uppercased()

            var value = ""
            if i < end && input[i] == "=" {
                i = input.index(after: i)
                skipSpaces()
                if i < end && input[i] == "\"" {
                    i = input.index(after: i)
                    let valueStart = i
                    while i < end && input[i] != "\"" {
                        i = input.index(after: i)
                    }
                    value = String(input[valueStart..<i])
                    if i < end { i = input.index(after: i) }
                } else {
                    let valueStart = i
                    while i < end && input[i] != "," {
                        i = input.index(after: i)
                    }
                    value = String(input[valueStart..<i]).trimmingCharacters(in: .whitespaces)
                }
            }
            if !key.isEmpty {
                result[key] = value
            }
            if i < end && input[i] == "," {
                i = input.index(after: i)
            }
        }
        return result
    }

    static func parseByteRange(_ raw: String) throws -> ByteRange {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            .trimmingCharacters(in: CharacterSet(charactersIn: "\""))
        let parts = trimmed.split(separator: "@", maxSplits: 1, omittingEmptySubsequences: false)
        guard let length = Int64(parts[0]), length >= 0 else {
            throw PlaylistError.invalidByteRange(raw)
        }
        var offset: Int64? = nil
        if parts.count == 2 {
            guard let parsed = Int64(parts[1]), parsed >= 0 else {
                throw PlaylistError.invalidByteRange(raw)
            }
            offset = parsed
        }
        return ByteRange(length: length, offset: offset)
    }

    private static func normalize(_ text: String) -> [String] {
        var content = text
        if content.hasPrefix("\u{FEFF}") {
            content.removeFirst()
        }
        return content
            .replacingOccurrences(of: "\r\n", with: "\n")
            .replacingOccurrences(of: "\r", with: "\n")
            .split(separator: "\n", omittingEmptySubsequences: false)
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
    }

    private static func parseMaster(_ lines: [String]) throws -> MasterPlaylist {
        var variants: [VariantStream] = []
        var pending: [String: String]?

        for line in lines {
            if line.hasPrefix("#EXT-X-STREAM-INF:") {
                let attrs = parseAttributes(String(line.dropFirst("#EXT-X-STREAM-INF:".count)))
                pending = attrs
                continue
            }
            if line.hasPrefix("#") {
                continue
            }
            guard let attrs = pending else { continue }
            let bandwidth = Int(attrs["BANDWIDTH"] ?? "") ?? Int(attrs["AVERAGE-BANDWIDTH"] ?? "") ?? 0
            variants.append(
                VariantStream(
                    bandwidth: bandwidth,
                    uri: line,
                    resolution: attrs["RESOLUTION"],
                    codecs: attrs["CODECS"]
                )
            )
            pending = nil
        }

        if variants.isEmpty {
            throw PlaylistError.emptyMaster
        }
        return MasterPlaylist(variants: variants)
    }

    private static func parseMedia(_ lines: [String]) throws -> MediaPlaylist {
        var mediaSequence: UInt64 = 0
        var hasEndList = false
        var targetDuration: Double?
        var currentKey = EncryptionInfo.none
        var currentMap: MapSegment?
        var pendingDuration: Double?
        var pendingRange: ByteRange?
        var segments: [MediaSegment] = []
        var lastRangeEndByURI: [String: Int64] = [:]
        var firstMap: MapSegment?

        for line in lines {
            if line.hasPrefix("#EXT-X-MEDIA-SEQUENCE:") {
                let raw = String(line.dropFirst("#EXT-X-MEDIA-SEQUENCE:".count))
                mediaSequence = UInt64(raw.trimmingCharacters(in: .whitespaces)) ?? 0
                continue
            }
            if line.hasPrefix("#EXT-X-TARGETDURATION:") {
                let raw = String(line.dropFirst("#EXT-X-TARGETDURATION:".count))
                targetDuration = Double(raw.trimmingCharacters(in: .whitespaces))
                continue
            }
            if line.hasPrefix("#EXT-X-ENDLIST") {
                hasEndList = true
                continue
            }
            if line.hasPrefix("#EXT-X-KEY:") {
                currentKey = try parseKey(String(line.dropFirst("#EXT-X-KEY:".count)))
                continue
            }
            if line.hasPrefix("#EXT-X-MAP:") {
                currentMap = try parseMap(String(line.dropFirst("#EXT-X-MAP:".count)), encryption: currentKey)
                if firstMap == nil {
                    firstMap = currentMap
                }
                continue
            }
            if line.hasPrefix("#EXTINF:") {
                pendingDuration = parseEXTINF(String(line.dropFirst("#EXTINF:".count)))
                continue
            }
            if line.hasPrefix("#EXT-X-BYTERANGE:") {
                pendingRange = try parseByteRange(String(line.dropFirst("#EXT-X-BYTERANGE:".count)))
                continue
            }
            if line.hasPrefix("#") {
                continue
            }

            guard pendingDuration != nil || pendingRange != nil else {
                continue
            }

            var range = pendingRange
            if var pending = range, pending.offset == nil {
                let implied = lastRangeEndByURI[line] ?? 0
                pending.offset = implied
                range = pending
            }
            if let range {
                lastRangeEndByURI[line] = range.resolvedOffset + range.length
            }

            let index = segments.count
            let sequence = mediaSequence + UInt64(index)
            segments.append(
                MediaSegment(
                    index: index,
                    uri: line,
                    duration: pendingDuration ?? 0,
                    mediaSequence: sequence,
                    byteRange: range,
                    encryption: currentKey,
                    map: currentMap
                )
            )
            pendingDuration = nil
            pendingRange = nil
        }

        if let pendingDuration, pendingDuration >= 0, segments.isEmpty {
            throw PlaylistError.missingSegmentURI
        }

        return MediaPlaylist(
            mediaSequence: mediaSequence,
            hasEndList: hasEndList,
            targetDuration: targetDuration,
            segments: segments,
            map: firstMap
        )
    }

    private static func parseEXTINF(_ raw: String) -> Double {
        let durationPart = raw.split(separator: ",", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? raw
        return Double(durationPart.trimmingCharacters(in: .whitespaces)) ?? 0
    }

    private static func parseKey(_ raw: String) throws -> EncryptionInfo {
        let attrs = parseAttributes(raw)
        let method = EncryptMethod.parse(attrs["METHOD"] ?? "NONE")
        switch method {
        case .sampleAES:
            throw PlaylistError.unsupportedEncryption("SAMPLE-AES")
        case .other(let name):
            throw PlaylistError.unsupportedEncryption(name)
        case .none:
            return .none
        case .aes128:
            guard let uri = attrs["URI"], !uri.isEmpty else {
                throw DownloadError.missingKeyURI
            }
            var iv: Data? = nil
            if let ivRaw = attrs["IV"], !ivRaw.isEmpty {
                iv = try AES128.parseIV(ivRaw)
            }
            return EncryptionInfo(method: .aes128, uri: uri, iv: iv)
        }
    }

    private static func parseMap(_ raw: String, encryption: EncryptionInfo) throws -> MapSegment {
        let attrs = parseAttributes(raw)
        guard let uri = attrs["URI"], !uri.isEmpty else {
            throw PlaylistError.invalidAttribute("EXT-X-MAP missing URI")
        }
        var range: ByteRange? = nil
        if let rawRange = attrs["BYTERANGE"], !rawRange.isEmpty {
            range = try parseByteRange(rawRange)
        }
        return MapSegment(uri: uri, byteRange: range, encryption: encryption)
    }
}
