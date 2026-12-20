// SPDX-License-Identifier: LicenseRef-MITNC-1.0
import Foundation

public enum PlaylistError: Error, Equatable, CustomStringConvertible {
    case notPlaylist
    case emptyMaster
    case unsupportedEncryption(String)
    case invalidAttribute(String)
    case invalidByteRange(String)
    case invalidIV(String)
    case missingSegmentURI

    public var description: String {
        switch self {
        case .notPlaylist:
            return "content is not an HLS playlist (missing #EXTM3U)"
        case .emptyMaster:
            return "master playlist has no EXT-X-STREAM-INF variants"
        case .unsupportedEncryption(let method):
            return "unsupported encryption METHOD=\(method)"
        case .invalidAttribute(let detail):
            return "invalid playlist attribute: \(detail)"
        case .invalidByteRange(let detail):
            return "invalid EXT-X-BYTERANGE: \(detail)"
        case .invalidIV(let detail):
            return "invalid IV: \(detail)"
        case .missingSegmentURI:
            return "playlist tag is missing a following URI"
        }
    }
}

public enum CryptoError: Error, Equatable, CustomStringConvertible {
    case invalidKeyLength(Int)
    case invalidIVLength(Int)
    case encryptFailed(Int32)
    case decryptFailed(Int32)

    public var description: String {
        switch self {
        case .invalidKeyLength(let n):
            return "AES-128 key must be 16 bytes, got \(n)"
        case .invalidIVLength(let n):
            return "AES-128 IV must be 16 bytes, got \(n)"
        case .encryptFailed(let status):
            return "AES-128-CBC encrypt failed (CommonCrypto status \(status))"
        case .decryptFailed(let status):
            return "AES-128-CBC decrypt failed (CommonCrypto status \(status))"
        }
    }
}

public enum DownloadError: Error, CustomStringConvertible {
    case invalidURL(String)
    case httpStatus(Int, String)
    case emptyBody(String)
    case tooManyMasterRedirects
    case missingKeyURI
    case mergeFailed(String)
    case io(String)

    public var description: String {
        switch self {
        case .invalidURL(let s):
            return "invalid URL: \(s)"
        case .httpStatus(let code, let url):
            return "HTTP \(code) for \(url)"
        case .emptyBody(let url):
            return "empty response body for \(url)"
        case .tooManyMasterRedirects:
            return "too many nested master playlists"
        case .missingKeyURI:
            return "EXT-X-KEY METHOD=AES-128 is missing URI"
        case .mergeFailed(let s):
            return "merge failed: \(s)"
        case .io(let s):
            return s
        }
    }
}

public struct ByteRange: Equatable, Sendable {
    public var length: Int64
    /// `nil` means the offset is implied by the previous sub-range of the same resource.
    public var offset: Int64?

    public init(length: Int64, offset: Int64?) {
        self.length = length
        self.offset = offset
    }

    public var resolvedOffset: Int64 { offset ?? 0 }

    public var httpRangeHeader: String {
        let start = resolvedOffset
        let end = start + length - 1
        return "bytes=\(start)-\(end)"
    }
}

public enum EncryptMethod: Equatable, Sendable {
    case none
    case aes128
    case sampleAES
    case other(String)

    public static func parse(_ raw: String) -> EncryptMethod {
        switch raw.uppercased() {
        case "NONE":
            return .none
        case "AES-128":
            return .aes128
        case "SAMPLE-AES":
            return .sampleAES
        default:
            return .other(raw)
        }
    }
}

public struct EncryptionInfo: Equatable, Sendable {
    public var method: EncryptMethod
    public var uri: String?
    public var iv: Data?

    public init(method: EncryptMethod = .none, uri: String? = nil, iv: Data? = nil) {
        self.method = method
        self.uri = uri
        self.iv = iv
    }

    public static let none = EncryptionInfo()

    public var isEncrypted: Bool { method == .aes128 }
}

public struct VariantStream: Equatable, Sendable {
    public var bandwidth: Int
    public var uri: String
    public var resolution: String?
    public var codecs: String?

    public init(bandwidth: Int, uri: String, resolution: String? = nil, codecs: String? = nil) {
        self.bandwidth = bandwidth
        self.uri = uri
        self.resolution = resolution
        self.codecs = codecs
    }
}

public struct MasterPlaylist: Equatable, Sendable {
    public var variants: [VariantStream]

    public init(variants: [VariantStream]) {
        self.variants = variants
    }

    public func highestBandwidth() -> VariantStream? {
        variants.max(by: { $0.bandwidth < $1.bandwidth })
    }
}

public struct MapSegment: Equatable, Sendable {
    public var uri: String
    public var byteRange: ByteRange?
    public var encryption: EncryptionInfo

    public init(uri: String, byteRange: ByteRange? = nil, encryption: EncryptionInfo = .none) {
        self.uri = uri
        self.byteRange = byteRange
        self.encryption = encryption
    }
}

public struct MediaSegment: Equatable, Sendable {
    public var index: Int
    public var uri: String
    public var duration: Double
    public var mediaSequence: UInt64
    public var byteRange: ByteRange?
    public var encryption: EncryptionInfo
    public var map: MapSegment?

    public init(
        index: Int,
        uri: String,
        duration: Double,
        mediaSequence: UInt64,
        byteRange: ByteRange? = nil,
        encryption: EncryptionInfo = .none,
        map: MapSegment? = nil
    ) {
        self.index = index
        self.uri = uri
        self.duration = duration
        self.mediaSequence = mediaSequence
        self.byteRange = byteRange
        self.encryption = encryption
        self.map = map
    }
}

public struct MediaPlaylist: Equatable, Sendable {
    public var mediaSequence: UInt64
    public var hasEndList: Bool
    public var targetDuration: Double?
    public var segments: [MediaSegment]
    public var map: MapSegment?

    public init(
        mediaSequence: UInt64 = 0,
        hasEndList: Bool = false,
        targetDuration: Double? = nil,
        segments: [MediaSegment] = [],
        map: MapSegment? = nil
    ) {
        self.mediaSequence = mediaSequence
        self.hasEndList = hasEndList
        self.targetDuration = targetDuration
        self.segments = segments
        self.map = map
    }

    public var isFMP4: Bool {
        if map != nil { return true }
        return segments.contains { segment in
            let path = segment.uri.split(separator: "?").first.map(String.init) ?? segment.uri
            let lower = path.lowercased()
            return lower.hasSuffix(".m4s") || lower.hasSuffix(".mp4") || lower.hasSuffix(".m4a") || lower.hasSuffix(".m4v")
        }
    }
}

public enum ParsedPlaylist: Equatable, Sendable {
    case master(MasterPlaylist)
    case media(MediaPlaylist)
}

public struct DownloadOptions: Sendable {
    public var playlistURL: URL
    public var outputDirectory: URL
    public var outputName: String
    public var workers: Int
    public var headers: [String: String]
    public var timeout: TimeInterval
    public var retries: Int

    public init(
        playlistURL: URL,
        outputDirectory: URL,
        outputName: String = "new",
        workers: Int = 5,
        headers: [String: String] = [:],
        timeout: TimeInterval = 30,
        retries: Int = 5
    ) {
        self.playlistURL = playlistURL
        self.outputDirectory = outputDirectory
        self.outputName = outputName
        self.workers = max(1, workers)
        self.headers = headers
        self.timeout = timeout
        self.retries = max(0, retries)
    }
}
