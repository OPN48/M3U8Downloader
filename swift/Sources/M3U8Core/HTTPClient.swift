// SPDX-License-Identifier: LicenseRef-MITNC-1.0
import Foundation

public final class HTTPClient: @unchecked Sendable {
    private let session: URLSession
    private let headers: [String: String]
    private let retries: Int

    public init(timeout: TimeInterval, retries: Int, headers: [String: String]) {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = timeout
        config.timeoutIntervalForResource = max(timeout * 4, timeout)
        config.httpAdditionalHeaders = ["User-Agent": "m3u8download/1.0"]
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        self.session = URLSession(configuration: config)
        self.headers = headers
        self.retries = max(0, retries)
    }

    public func getText(_ url: URL) async throws -> String {
        let data = try await get(url)
        if let text = String(data: data, encoding: .utf8) {
            return text
        }
        if let text = String(data: data, encoding: .isoLatin1) {
            return text
        }
        throw DownloadError.io("playlist is not valid text: \(url.absoluteString)")
    }

    public func get(_ url: URL, range: ByteRange? = nil) async throws -> Data {
        var lastError: Error = DownloadError.emptyBody(url.absoluteString)
        let attempts = retries + 1
        for attempt in 1...attempts {
            do {
                return try await getOnce(url, range: range)
            } catch {
                lastError = error
                if attempt == attempts || !shouldRetry(error) {
                    throw error
                }
                let delay = UInt64(min(attempt, 5)) * 300_000_000
                try await Task.sleep(nanoseconds: delay)
            }
        }
        throw lastError
    }

    private func getOnce(_ url: URL, range: ByteRange?) async throws -> Data {
        var request = URLRequest(url: url)
        request.httpMethod = "GET"
        request.cachePolicy = .reloadIgnoringLocalCacheData
        for (name, value) in headers {
            request.setValue(value, forHTTPHeaderField: name)
        }
        if let range {
            request.setValue(range.httpRangeHeader, forHTTPHeaderField: "Range")
        }

        let (data, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse else {
            throw DownloadError.httpStatus(-1, url.absoluteString)
        }
        let ok = (200...299).contains(http.statusCode)
        if !ok {
            throw DownloadError.httpStatus(http.statusCode, url.absoluteString)
        }
        if data.isEmpty {
            throw DownloadError.emptyBody(url.absoluteString)
        }
        if let range, http.statusCode == 200 {
            let start = Int(range.resolvedOffset)
            let end = start + Int(range.length)
            if start >= 0, end <= data.count, start < end {
                return data.subdata(in: start..<end)
            }
        }
        return data
    }

    private func shouldRetry(_ error: Error) -> Bool {
        if let download = error as? DownloadError {
            switch download {
            case .httpStatus(let code, _):
                return code == 408 || code == 429 || (500...599).contains(code)
            case .emptyBody:
                return true
            default:
                return false
            }
        }
        return true
    }
}
