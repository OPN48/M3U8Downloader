// SPDX-License-Identifier: LicenseRef-MITNC-1.0
import Foundation
import XCTest

enum TestSupport {
    static func testdataDirectory() -> URL? {
        let thisFile = URL(fileURLWithPath: #filePath)
        let repoRoot = thisFile
            .deletingLastPathComponent() // M3U8CoreTests
            .deletingLastPathComponent() // Tests
            .deletingLastPathComponent() // swift
            .deletingLastPathComponent() // repo
        let dir = repoRoot.appendingPathComponent("testdata")
        var isDir: ObjCBool = false
        if FileManager.default.fileExists(atPath: dir.path, isDirectory: &isDir), isDir.boolValue {
            return dir
        }
        return nil
    }

    static func loadTestdata(_ name: String) throws -> String? {
        guard let dir = testdataDirectory() else { return nil }
        let url = dir.appendingPathComponent(name)
        guard FileManager.default.fileExists(atPath: url.path) else { return nil }
        return try String(contentsOf: url, encoding: .utf8)
    }

    static func requireTestdata(_ name: String, fallback: String) throws -> String {
        if let text = try loadTestdata(name) {
            return text
        }
        return fallback
    }

    static func temporaryDirectory() throws -> URL {
        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent("m3u8download-tests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }
}
