// SPDX-License-Identifier: LicenseRef-MITNC-1.0
import XCTest
@testable import M3U8Core

final class MergeTests: XCTestCase {
    func testConcatenatePreservesOrder() throws {
        let dir = try TestSupport.temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: dir) }

        let a = dir.appendingPathComponent("00000_a.ts")
        let b = dir.appendingPathComponent("00001_b.ts")
        let c = dir.appendingPathComponent("00002_c.ts")
        try Data("AAA".utf8).write(to: a)
        try Data("BB".utf8).write(to: b)
        try Data("C".utf8).write(to: c)

        let out = dir.appendingPathComponent("merged.ts")
        try Merger.concatenate(files: [a, b, c], to: out)
        XCTAssertEqual(try Data(contentsOf: out), Data("AAABBC".utf8))
    }

    func testFMP4MergeWritesInitThenFragments() throws {
        let dir = try TestSupport.temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: dir) }

        let initSeg = dir.appendingPathComponent("map_00000_init.mp4")
        let s0 = dir.appendingPathComponent("00000_seg0.m4s")
        let s1 = dir.appendingPathComponent("00001_seg1.m4s")
        try Data("INIT".utf8).write(to: initSeg)
        try Data("FRAG0".utf8).write(to: s0)
        try Data("FRAG1".utf8).write(to: s1)

        let result = try Merger.merge(
            files: [initSeg, s0, s1],
            outputDirectory: dir,
            outputName: "movie",
            isFMP4: true,
            ffmpegPath: "/nonexistent/ffmpeg"
        )
        XCTAssertFalse(result.usedFFmpeg)
        XCTAssertEqual(result.mergedFile.lastPathComponent, "movie.mp4")
        XCTAssertEqual(try Data(contentsOf: result.mergedFile), Data("INITFRAG0FRAG1".utf8))
        XCTAssertNotNil(result.hint)
    }

    func testTSMergeWithoutFFmpegKeepsTS() throws {
        let dir = try TestSupport.temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: dir) }

        let s0 = dir.appendingPathComponent("00000_seg0.ts")
        let s1 = dir.appendingPathComponent("00001_seg1.ts")
        try Data([0x47, 0x00]).write(to: s0)
        try Data([0x47, 0x01]).write(to: s1)

        let result = try Merger.merge(
            files: [s0, s1],
            outputDirectory: dir,
            outputName: "clip",
            isFMP4: false,
            ffmpegPath: "/nonexistent/ffmpeg"
        )
        XCTAssertFalse(result.usedFFmpeg)
        XCTAssertEqual(result.mergedFile.lastPathComponent, "clip.ts")
        XCTAssertEqual(try Data(contentsOf: result.mergedFile), Data([0x47, 0x00, 0x47, 0x01]))
    }

    func testMergeFailsWhenSegmentMissing() throws {
        let dir = try TestSupport.temporaryDirectory()
        defer { try? FileManager.default.removeItem(at: dir) }
        let missing = dir.appendingPathComponent("nope.ts")
        let out = dir.appendingPathComponent("out.ts")
        XCTAssertThrowsError(try Merger.concatenate(files: [missing], to: out))
    }
}
