// SPDX-License-Identifier: LicenseRef-MITNC-1.0
import XCTest
@testable import M3U8Core

final class ParserTests: XCTestCase {
    func testRejectsNonPlaylist() {
        XCTAssertThrowsError(try PlaylistParser.parse("not a playlist")) { error in
            XCTAssertEqual(error as? PlaylistError, .notPlaylist)
        }
    }

    func testMasterSelectsHighestBandwidth() throws {
        let text = try TestSupport.requireTestdata("master.m3u8", fallback: """
        #EXTM3U
        #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
        low/index.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=2400000,RESOLUTION=1280x720
        high/index.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=1400000,RESOLUTION=854x480
        mid/index.m3u8
        """)
        let parsed = try PlaylistParser.parse(text)
        guard case .master(let master) = parsed else {
            return XCTFail("expected master playlist")
        }
        XCTAssertEqual(master.variants.count, 3)
        let best = try XCTUnwrap(master.highestBandwidth())
        XCTAssertEqual(best.bandwidth, 2_400_000)
        XCTAssertEqual(best.uri, "high/index.m3u8")
    }

    func testMasterRootRelativeURI() throws {
        let text = try TestSupport.requireTestdata("master_root_relative.m3u8", fallback: """
        #EXTM3U
        #EXT-X-STREAM-INF:BANDWIDTH=500000
        /low/index.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=1500000
        /path/index.m3u8
        """)
        guard case .master(let master) = try PlaylistParser.parse(text) else {
            return XCTFail("expected master playlist")
        }
        let best = try XCTUnwrap(master.highestBandwidth())
        XCTAssertEqual(best.bandwidth, 1_500_000)
        XCTAssertEqual(best.uri, "/path/index.m3u8")

        let base = URL(string: "https://cdn.example.com/foo/master.m3u8")!
        let resolved = try URLResolver.resolve(best.uri, against: base)
        XCTAssertEqual(resolved.absoluteString, "https://cdn.example.com/path/index.m3u8")
    }

    func testSimpleMediaPlaylist() throws {
        let text = try TestSupport.requireTestdata("media_simple.m3u8", fallback: """
        #EXTM3U
        #EXT-X-VERSION:3
        #EXT-X-TARGETDURATION:10
        #EXT-X-MEDIA-SEQUENCE:0
        #EXTINF:9.009,
        seg0.ts
        #EXTINF:9.009,
        seg1.ts
        #EXTINF:3.003,
        seg2.ts
        #EXT-X-ENDLIST
        """)
        let media = try PlaylistParser.parseMedia(text)
        XCTAssertTrue(media.hasEndList)
        XCTAssertEqual(media.mediaSequence, 0)
        XCTAssertEqual(media.segments.count, 3)
        XCTAssertEqual(media.segments.map(\.uri), ["seg0.ts", "seg1.ts", "seg2.ts"])
        XCTAssertEqual(media.segments[0].duration, 9.009, accuracy: 0.0001)
        XCTAssertEqual(media.segments[2].duration, 3.003, accuracy: 0.0001)
        XCTAssertEqual(media.segments.map(\.mediaSequence), [0, 1, 2])
        XCTAssertFalse(media.isFMP4)
    }

    func testMediaSequenceAndLiveWarningFlag() throws {
        let text = try TestSupport.requireTestdata("media_live_no_endlist.m3u8", fallback: """
        #EXTM3U
        #EXT-X-MEDIA-SEQUENCE:100
        #EXTINF:6.000,
        live100.ts
        #EXTINF:6.000,
        live101.ts
        #EXTINF:6.000,
        live102.ts
        """)
        let media = try PlaylistParser.parseMedia(text)
        XCTAssertFalse(media.hasEndList)
        XCTAssertEqual(media.mediaSequence, 100)
        XCTAssertEqual(media.segments.map(\.mediaSequence), [100, 101, 102])
        XCTAssertEqual(media.segments.map(\.uri), ["live100.ts", "live101.ts", "live102.ts"])
    }

    func testURLResolveAgainstMediaPaths() throws {
        let text = try TestSupport.requireTestdata("media_paths.m3u8", fallback: """
        #EXTM3U
        #EXT-X-MEDIA-SEQUENCE:10
        #EXTINF:6.000,
        clips/rel.ts
        #EXTINF:6.000,
        /media/root.ts
        #EXTINF:6.000,
        https://cdn.example.com/hls/abs-https.ts
        #EXTINF:6.000,
        http://cdn.example.com/hls/abs-http.ts
        #EXTINF:6.000,
        clips/query.ts?token=abc123&n=1
        #EXT-X-ENDLIST
        """)
        let media = try PlaylistParser.parseMedia(text)
        XCTAssertEqual(media.mediaSequence, 10)
        XCTAssertEqual(media.segments.count, 5)

        let base = URL(string: "https://origin.example.com/vod/index.m3u8")!
        let resolved = try media.segments.map { try URLResolver.resolve($0.uri, against: base).absoluteString }
        XCTAssertEqual(resolved[0], "https://origin.example.com/vod/clips/rel.ts")
        XCTAssertEqual(resolved[1], "https://origin.example.com/media/root.ts")
        XCTAssertEqual(resolved[2], "https://cdn.example.com/hls/abs-https.ts")
        XCTAssertEqual(resolved[3], "http://cdn.example.com/hls/abs-http.ts")
        XCTAssertEqual(resolved[4], "https://origin.example.com/vod/clips/query.ts?token=abc123&n=1")
    }

    func testProtocolRelativeURL() throws {
        let base = URL(string: "https://origin.example.com/a/b.m3u8")!
        let url = try URLResolver.resolve("//cdn.example.com/x.ts?k=1", against: base)
        XCTAssertEqual(url.absoluteString, "https://cdn.example.com/x.ts?k=1")
    }

    func testAES128WithoutIVUsesMediaSequence() throws {
        let text = try TestSupport.requireTestdata("media_aes128_no_iv.m3u8", fallback: """
        #EXTM3U
        #EXT-X-MEDIA-SEQUENCE:5
        #EXT-X-KEY:METHOD=AES-128,URI="https://example.com/keys/enc.key"
        #EXTINF:10.000,
        enc0.ts
        #EXTINF:10.000,
        enc1.ts
        #EXTINF:10.000,
        enc2.ts
        #EXT-X-ENDLIST
        """)
        let media = try PlaylistParser.parseMedia(text)
        XCTAssertEqual(media.segments.count, 3)
        for segment in media.segments {
            XCTAssertEqual(segment.encryption.method, .aes128)
            XCTAssertEqual(segment.encryption.uri, "https://example.com/keys/enc.key")
            XCTAssertNil(segment.encryption.iv)
        }
        XCTAssertEqual(media.segments.map(\.mediaSequence), [5, 6, 7])
        XCTAssertEqual(AES128.iv(forMediaSequence: 5), Data([0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 5]))
    }

    func testAES128WithExplicitIV() throws {
        let text = try TestSupport.requireTestdata("media_aes128_with_iv.m3u8", fallback: """
        #EXTM3U
        #EXT-X-MEDIA-SEQUENCE:0
        #EXT-X-KEY:METHOD=AES-128,URI="enc.key",IV=0x0123456789ABCDEF0123456789ABCDEF
        #EXTINF:10.000,
        enc0.ts
        #EXTINF:10.000,
        enc1.ts
        #EXT-X-ENDLIST
        """)
        let media = try PlaylistParser.parseMedia(text)
        let expected = try AES128.parseIV("0x0123456789ABCDEF0123456789ABCDEF")
        XCTAssertEqual(media.segments[0].encryption.iv, expected)
        XCTAssertEqual(media.segments[1].encryption.iv, expected)
        XCTAssertEqual(media.segments[0].encryption.uri, "enc.key")
    }

    func testKeyRotationAndMethodNone() throws {
        let text = try TestSupport.requireTestdata("media_aes128_rotate.m3u8", fallback: """
        #EXTM3U
        #EXT-X-MEDIA-SEQUENCE:0
        #EXT-X-KEY:METHOD=AES-128,URI="key1.bin"
        #EXTINF:4.000,
        a.ts
        #EXTINF:4.000,
        b.ts
        #EXT-X-KEY:METHOD=AES-128,URI="key2.bin",IV=0x00000000000000000000000000000001
        #EXTINF:4.000,
        c.ts
        #EXT-X-KEY:METHOD=NONE
        #EXTINF:4.000,
        d.ts
        #EXT-X-ENDLIST
        """)
        let media = try PlaylistParser.parseMedia(text)
        XCTAssertEqual(media.segments.count, 4)
        XCTAssertEqual(media.segments[0].encryption.uri, "key1.bin")
        XCTAssertEqual(media.segments[1].encryption.uri, "key1.bin")
        XCTAssertNil(media.segments[0].encryption.iv)
        XCTAssertEqual(media.segments[2].encryption.uri, "key2.bin")
        XCTAssertEqual(media.segments[2].encryption.iv, try AES128.parseIV("0x00000000000000000000000000000001"))
        XCTAssertEqual(media.segments[3].encryption.method, .none)
        XCTAssertFalse(media.segments[3].encryption.isEncrypted)
    }

    func testSampleAESIsRejected() throws {
        let text = try TestSupport.requireTestdata("media_sample_aes.m3u8", fallback: """
        #EXTM3U
        #EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://sample-aes-key",KEYFORMAT="com.apple.streamingkeydelivery"
        #EXTINF:10.000,
        seg0.ts
        #EXT-X-ENDLIST
        """)
        XCTAssertThrowsError(try PlaylistParser.parse(text)) { error in
            XCTAssertEqual(error as? PlaylistError, .unsupportedEncryption("SAMPLE-AES"))
        }
    }

    func testByteRangeImplicitOffsets() throws {
        let text = try TestSupport.requireTestdata("media_byterange.m3u8", fallback: """
        #EXTM3U
        #EXT-X-MEDIA-SEQUENCE:0
        #EXTINF:10.000,
        #EXT-X-BYTERANGE:75232@0
        file.ts
        #EXTINF:10.000,
        #EXT-X-BYTERANGE:82112
        file.ts
        #EXTINF:10.000,
        #EXT-X-BYTERANGE:69864@200000
        other.ts
        #EXT-X-ENDLIST
        """)
        let media = try PlaylistParser.parseMedia(text)
        XCTAssertEqual(media.segments.count, 3)
        XCTAssertEqual(media.segments[0].byteRange, ByteRange(length: 75232, offset: 0))
        XCTAssertEqual(media.segments[1].byteRange, ByteRange(length: 82112, offset: 75232))
        XCTAssertEqual(media.segments[2].byteRange, ByteRange(length: 69864, offset: 200000))
        XCTAssertEqual(media.segments[1].byteRange?.httpRangeHeader, "bytes=75232-157343")
    }

    func testMapFMP4() throws {
        let text = try TestSupport.requireTestdata("media_map_fmp4.m3u8", fallback: """
        #EXTM3U
        #EXT-X-MAP:URI="init.mp4"
        #EXTINF:6.000,
        seg0.m4s
        #EXTINF:6.000,
        seg1.m4s
        #EXTINF:6.000,
        seg2.mp4
        #EXT-X-ENDLIST
        """)
        let media = try PlaylistParser.parseMedia(text)
        XCTAssertEqual(media.map?.uri, "init.mp4")
        XCTAssertTrue(media.isFMP4)
        XCTAssertEqual(media.segments.count, 3)
        XCTAssertEqual(media.segments[0].map?.uri, "init.mp4")
        XCTAssertEqual(media.segments.map(\.uri), ["seg0.m4s", "seg1.m4s", "seg2.mp4"])
    }

    func testQuotedURIWithComma() throws {
        let text = """
        #EXTM3U
        #EXT-X-KEY:METHOD=AES-128,URI="https://example.com/key?a=1,b=2",IV=0x01
        #EXTINF:1.0,
        seg.ts
        #EXT-X-ENDLIST
        """
        let media = try PlaylistParser.parseMedia(text)
        XCTAssertEqual(media.segments[0].encryption.uri, "https://example.com/key?a=1,b=2")
        XCTAssertEqual(media.segments[0].encryption.iv?.last, 0x01)
    }

    func testIndexPrefixedFilenames() {
        XCTAssertEqual(HLSDownloader.indexedName(index: 0, uri: "seg0.ts", prefix: nil), "00000_seg0.ts")
        XCTAssertEqual(
            HLSDownloader.indexedName(index: 4, uri: "clips/query.ts?token=abc123&n=1", prefix: nil),
            "00004_query.ts"
        )
        XCTAssertEqual(HLSDownloader.indexedName(index: 0, uri: "init.mp4", prefix: "map"), "map_00000_init.mp4")
    }
}
