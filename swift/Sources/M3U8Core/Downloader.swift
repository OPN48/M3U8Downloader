// SPDX-License-Identifier: LicenseRef-MITNC-1.0
import Foundation

public final class HLSDownloader: @unchecked Sendable {
    private let options: DownloadOptions
    private let client: HTTPClient
    private let log: (String) -> Void

    public init(options: DownloadOptions, log: @escaping (String) -> Void = { print($0) }) {
        self.options = options
        self.client = HTTPClient(timeout: options.timeout, retries: options.retries, headers: options.headers)
        self.log = log
    }

    @discardableResult
    public func run() async throws -> Merger.Result {
        try FileManager.default.createDirectory(at: options.outputDirectory, withIntermediateDirectories: true)

        let (mediaURL, playlist) = try await loadMediaPlaylist(from: options.playlistURL)

        if !playlist.hasEndList {
            log("warning: playlist has no #EXT-X-ENDLIST; downloading the current snapshot (\(playlist.segments.count) segments)")
        }
        if playlist.segments.isEmpty {
            throw DownloadError.io("media playlist contains no segments")
        }

        log("media playlist: \(playlist.segments.count) segments, sequence=\(playlist.mediaSequence), fMP4=\(playlist.isFMP4)")

        let jobs = try buildJobs(playlist: playlist, mediaURL: mediaURL)
        let files = try await downloadAll(jobs: jobs)
        let ordered = jobs.indices.compactMap { files[$0] }

        let result = try Merger.merge(
            files: ordered,
            outputDirectory: options.outputDirectory,
            outputName: options.outputName,
            isFMP4: playlist.isFMP4
        )
        if let hint = result.hint {
            log(hint)
        } else {
            log("wrote \(result.mergedFile.path)")
        }
        return result
    }

    struct Job: Sendable {
        var sourceURL: URL
        var destination: URL
        var byteRange: ByteRange?
        var encryption: EncryptionInfo
        var mediaSequence: UInt64
        var playlistURL: URL
        var label: String
    }

    private func loadMediaPlaylist(from url: URL) async throws -> (URL, MediaPlaylist) {
        var current = url
        for _ in 0..<8 {
            log("GET \(current.absoluteString)")
            let text = try await client.getText(current)
            switch try PlaylistParser.parse(text) {
            case .media(let media):
                return (current, media)
            case .master(let master):
                guard let variant = master.highestBandwidth() else {
                    throw PlaylistError.emptyMaster
                }
                log("master playlist: selected BANDWIDTH=\(variant.bandwidth) \(variant.uri)")
                current = try URLResolver.resolve(variant.uri, against: current)
            }
        }
        throw DownloadError.tooManyMasterRedirects
    }

    func buildJobs(playlist: MediaPlaylist, mediaURL: URL) throws -> [Job] {
        var jobs: [Job] = []
        var mapIndex = 0
        var lastMapKey: String?

        for segment in playlist.segments {
            if let map = segment.map {
                let mapKey = map.uri + "|" + (map.byteRange.map { "\($0.length)@\($0.resolvedOffset)" } ?? "")
                if lastMapKey != mapKey {
                    let dest = options.outputDirectory.appendingPathComponent(
                        Self.indexedName(index: mapIndex, uri: map.uri, prefix: "map")
                    )
                    jobs.append(
                        Job(
                            sourceURL: try URLResolver.resolve(map.uri, against: mediaURL),
                            destination: dest,
                            byteRange: map.byteRange,
                            encryption: map.encryption,
                            mediaSequence: segment.mediaSequence,
                            playlistURL: mediaURL,
                            label: "map"
                        )
                    )
                    lastMapKey = mapKey
                    mapIndex += 1
                }
            }

            let dest = options.outputDirectory.appendingPathComponent(
                Self.indexedName(index: segment.index, uri: segment.uri, prefix: nil)
            )
            jobs.append(
                Job(
                    sourceURL: try URLResolver.resolve(segment.uri, against: mediaURL),
                    destination: dest,
                    byteRange: segment.byteRange,
                    encryption: segment.encryption,
                    mediaSequence: segment.mediaSequence,
                    playlistURL: mediaURL,
                    label: "segment"
                )
            )
        }
        return jobs
    }

    private func downloadAll(jobs: [Job]) async throws -> [URL?] {
        let keyStore = KeyStore()
        var results = Array<URL?>(repeating: nil, count: jobs.count)
        let totalSegments = jobs.filter { $0.label == "segment" }.count

        try await withThrowingTaskGroup(of: (Int, URL).self) { group in
            var next = 0
            var running = 0

            func startNext() {
                while running < options.workers && next < jobs.count {
                    let index = next
                    next += 1
                    running += 1
                    let job = jobs[index]
                    group.addTask {
                        let file = try await self.fetchJob(job, keyStore: keyStore, totalSegments: totalSegments)
                        return (index, file)
                    }
                }
            }

            startNext()
            for try await (index, file) in group {
                results[index] = file
                running -= 1
                startNext()
            }
        }
        return results
    }

    private func fetchJob(_ job: Job, keyStore: KeyStore, totalSegments: Int) async throws -> URL {
        if Self.isComplete(job.destination) {
            log("skip completed \(job.destination.lastPathComponent)")
            return job.destination
        }

        let rangeNote = job.byteRange.map { " [\($0.httpRangeHeader)]" } ?? ""
        log("GET \(job.sourceURL.absoluteString)\(rangeNote)")
        var data = try await client.get(job.sourceURL, range: job.byteRange)

        if job.encryption.isEncrypted {
            let key = try await loadKey(job.encryption, playlistURL: job.playlistURL, store: keyStore)
            let iv = job.encryption.iv ?? AES128.iv(forMediaSequence: job.mediaSequence)
            data = try AES128.decryptCBC(ciphertext: data, key: key, iv: iv)
        }

        try writeAtomically(data, to: job.destination)
        if job.label == "segment" {
            log("saved \(job.destination.lastPathComponent) (\(totalSegments) segments)")
        } else {
            log("saved \(job.destination.lastPathComponent)")
        }
        return job.destination
    }

    private func loadKey(_ info: EncryptionInfo, playlistURL: URL, store: KeyStore) async throws -> Data {
        guard let uri = info.uri else { throw DownloadError.missingKeyURI }
        if let cached = await store.get(uri) {
            return cached
        }
        let keyURL = try URLResolver.resolve(uri, against: playlistURL)
        let data = try await client.get(keyURL)
        guard data.count == AES128.keySize else {
            throw CryptoError.invalidKeyLength(data.count)
        }
        await store.set(uri, data)
        return data
    }

    private func writeAtomically(_ data: Data, to destination: URL) throws {
        let tmp = destination.appendingPathExtension("part")
        try data.write(to: tmp, options: .atomic)
        if FileManager.default.fileExists(atPath: destination.path) {
            try FileManager.default.removeItem(at: destination)
        }
        try FileManager.default.moveItem(at: tmp, to: destination)
    }

    public static func indexedName(index: Int, uri: String, prefix: String?) -> String {
        let raw = uri.split(separator: "?").first.map(String.init) ?? uri
        var base = URL(fileURLWithPath: raw).lastPathComponent
        if base.isEmpty || base == "/" {
            base = "segment"
        }
        let safe = base.replacingOccurrences(of: "/", with: "_")
        if let prefix {
            return String(format: "%@_%05d_%@", prefix, index, safe)
        }
        return String(format: "%05d_%@", index, safe)
    }

    static func isComplete(_ url: URL) -> Bool {
        guard let attrs = try? FileManager.default.attributesOfItem(atPath: url.path),
              let size = attrs[.size] as? NSNumber else {
            return false
        }
        return size.intValue > 0
    }
}

private actor KeyStore {
    private var keys: [String: Data] = [:]

    func get(_ uri: String) -> Data? { keys[uri] }

    func set(_ uri: String, _ data: Data) {
        keys[uri] = data
    }
}
