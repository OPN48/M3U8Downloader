// SPDX-License-Identifier: LicenseRef-MITNC-1.0
import Foundation

public enum URLResolver {
    /// Resolve an HLS URI against a playlist base URL.
    /// Handles absolute http(s), protocol-relative `//`, root-relative `/`, and relative paths.
    /// Query strings on the reference are preserved.
    public static func resolve(_ reference: String, against base: URL) throws -> URL {
        let trimmed = reference.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            throw DownloadError.invalidURL(reference)
        }

        let lower = trimmed.lowercased()
        if lower.hasPrefix("http://") || lower.hasPrefix("https://") {
            guard let url = URL(string: trimmed) else {
                throw DownloadError.invalidURL(trimmed)
            }
            return url
        }

        if trimmed.hasPrefix("//") {
            let scheme = base.scheme ?? "https"
            guard let url = URL(string: scheme + ":" + trimmed) else {
                throw DownloadError.invalidURL(trimmed)
            }
            return url
        }

        guard let resolved = URL(string: trimmed, relativeTo: base)?.absoluteURL else {
            throw DownloadError.invalidURL(trimmed)
        }
        return resolved
    }
}
