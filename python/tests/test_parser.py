import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from m3u8_downloader.crypto import iv_from_media_sequence, parse_iv_attribute, segment_iv
from m3u8_downloader.parser import (
    MasterPlaylist,
    MediaPlaylist,
    PlaylistError,
    parse_playlist,
    select_best_variant,
)
from m3u8_downloader.urlutil import resolve_url


MASTER = """#EXTM3U
#EXT-X-STREAM-INF:PROGRAM-ID=1,BANDWIDTH=800000,RESOLUTION=1080x608
1000k/hls/index.m3u8
#EXT-X-STREAM-INF:PROGRAM-ID=1,BANDWIDTH=1400000,RESOLUTION=1280x720
1400k/hls/index.m3u8
#EXT-X-STREAM-INF:PROGRAM-ID=1,BANDWIDTH=500000,RESOLUTION=640x360
500k/hls/index.m3u8
"""

MEDIA = """#EXTM3U
#EXT-X-VERSION:3
#EXT-X-MEDIA-SEQUENCE:7
#EXT-X-TARGETDURATION:10
#EXTINF:4.0,
seg0.ts
#EXTINF:4.0,
seg1.ts
#EXT-X-ENDLIST
"""


class ParserTests(unittest.TestCase):
    def test_master_selects_highest_bandwidth(self):
        playlist = parse_playlist(MASTER, "https://cdn.example.com/show/index.m3u8")
        self.assertIsInstance(playlist, MasterPlaylist)
        best = select_best_variant(playlist)
        self.assertEqual(best.bandwidth, 1400000)
        self.assertEqual(
            best.uri, "https://cdn.example.com/show/1400k/hls/index.m3u8"
        )

    def test_url_resolve_absolute_protocol_root_relative_and_query(self):
        base = "https://cdn.example.com/a/b/playlist.m3u8?token=abc"
        self.assertEqual(
            resolve_url(base, "https://other.example.com/x.ts?sig=1"),
            "https://other.example.com/x.ts?sig=1",
        )
        self.assertEqual(
            resolve_url(base, "http://other.example.com/x.ts"),
            "http://other.example.com/x.ts",
        )
        self.assertEqual(
            resolve_url(base, "//media.example.com/v/seg.ts?k=9"),
            "https://media.example.com/v/seg.ts?k=9",
        )
        self.assertEqual(
            resolve_url(base, "/root/seg.ts?x=1"),
            "https://cdn.example.com/root/seg.ts?x=1",
        )
        self.assertEqual(
            resolve_url(base, "rel/seg.ts?keep=yes"),
            "https://cdn.example.com/a/b/rel/seg.ts?keep=yes",
        )
        self.assertEqual(
            resolve_url(base, "seg.ts?keep=yes"),
            "https://cdn.example.com/a/b/seg.ts?keep=yes",
        )

    def test_parser_resolves_segment_urls_and_media_sequence(self):
        playlist = parse_playlist(
            MEDIA, "https://cdn.example.com/live/index.m3u8?token=1"
        )
        self.assertIsInstance(playlist, MediaPlaylist)
        self.assertEqual(playlist.media_sequence, 7)
        self.assertTrue(playlist.has_endlist)
        self.assertEqual(len(playlist.segments), 2)
        self.assertEqual(
            playlist.segments[0].uri,
            "https://cdn.example.com/live/seg0.ts",
        )
        self.assertEqual(playlist.segments[0].media_sequence, 7)
        self.assertEqual(playlist.segments[1].media_sequence, 8)

    def test_missing_endlist_is_detected(self):
        text = """#EXTM3U
#EXTINF:2.0,
a.ts
"""
        playlist = parse_playlist(text, "https://example.com/p.m3u8")
        self.assertFalse(playlist.has_endlist)

    def test_aes_iv_attribute_and_sequence_fallback(self):
        text = """#EXTM3U
#EXT-X-MEDIA-SEQUENCE:3
#EXT-X-KEY:METHOD=AES-128,URI="keys/k.bin",IV=0x0000000000000000000000000000002A
#EXTINF:4.0,
enc0.ts
#EXT-X-KEY:METHOD=AES-128,URI="keys/k2.bin"
#EXTINF:4.0,
enc1.ts
#EXT-X-KEY:METHOD=NONE
#EXTINF:4.0,
plain.ts
#EXT-X-ENDLIST
"""
        playlist = parse_playlist(text, "https://cdn.example.com/v/index.m3u8")
        first, second, third = playlist.segments
        self.assertEqual(first.key.method, "AES-128")
        self.assertEqual(first.key.uri, "https://cdn.example.com/v/keys/k.bin")
        self.assertEqual(
            first.key.iv, parse_iv_attribute("0x0000000000000000000000000000002A")
        )
        self.assertEqual(segment_iv(first.key.iv, first.media_sequence), first.key.iv)

        self.assertIsNone(second.key.iv)
        self.assertEqual(second.media_sequence, 4)
        self.assertEqual(
            segment_iv(second.key.iv, second.media_sequence),
            iv_from_media_sequence(4),
        )
        self.assertNotEqual(
            segment_iv(second.key.iv, second.media_sequence),
            b"0123456789abcdef",
        )

        self.assertEqual(third.key.method, "NONE")
        self.assertFalse(third.key.encrypted)

    def test_map_and_byterange(self):
        text = """#EXTM3U
#EXT-X-MAP:URI="init.mp4",BYTERANGE="720@0"
#EXTINF:4.0,
#EXT-X-BYTERANGE:1000@720
media.mp4
#EXTINF:4.0,
#EXT-X-BYTERANGE:800
media.mp4
#EXT-X-DISCONTINUITY
#EXTINF:4.0,
next.m4s
#EXT-X-ENDLIST
"""
        playlist = parse_playlist(text, "https://cdn.example.com/fmp4/index.m3u8")
        self.assertTrue(playlist.is_fmp4)
        self.assertEqual(len(playlist.maps), 1)
        self.assertEqual(
            playlist.maps[0].uri, "https://cdn.example.com/fmp4/init.mp4"
        )
        self.assertEqual(playlist.maps[0].byterange.length, 720)
        self.assertEqual(playlist.maps[0].byterange.offset, 0)

        first, second, third = playlist.segments
        self.assertEqual(first.uri, "https://cdn.example.com/fmp4/media.mp4")
        self.assertEqual(first.resolved_byterange, (720, 1000))
        self.assertEqual(second.resolved_byterange, (1720, 800))
        self.assertTrue(third.discontinuity)
        self.assertEqual(third.uri, "https://cdn.example.com/fmp4/next.m4s")
        self.assertIs(first.map, playlist.maps[0])

    def test_sample_aes_rejected(self):
        text = """#EXTM3U
#EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://key"
#EXTINF:4.0,
seg.ts
#EXT-X-ENDLIST
"""
        with self.assertRaises(PlaylistError) as ctx:
            parse_playlist(text, "https://example.com/p.m3u8")
        self.assertIn("SAMPLE-AES", str(ctx.exception))

    def test_root_relative_and_protocol_relative_in_playlist(self):
        master = """#EXTM3U
#EXT-X-STREAM-INF:BANDWIDTH=1000000
/ppvod/child.m3u8?token=zz
"""
        playlist = parse_playlist(
            master, "https://v8.example.com/20180321/id/index.m3u8"
        )
        self.assertEqual(
            playlist.variants[0].uri,
            "https://v8.example.com/ppvod/child.m3u8?token=zz",
        )

        media = """#EXTM3U
#EXTINF:1.0,
//cdn.example.com/a.ts?sig=1
#EXT-X-ENDLIST
"""
        parsed = parse_playlist(media, "https://origin.example.com/p.m3u8")
        self.assertEqual(parsed.segments[0].uri, "https://cdn.example.com/a.ts?sig=1")

    def test_shared_testdata_fixtures_when_present(self):
        testdata = Path(__file__).resolve().parents[2] / "testdata"
        files = sorted(testdata.glob("*.m3u8")) if testdata.is_dir() else []
        if not files:
            self.skipTest("testdata/*.m3u8 not present")

        expected_path = testdata / "expected.json"
        expected = {}
        if expected_path.is_file():
            import json

            expected = json.loads(expected_path.read_text(encoding="utf-8"))

        base = "https://playlist.example.com/vod/index.m3u8"
        origin = "https://playlist.example.com"

        for path in files:
            text = path.read_text(encoding="utf-8")
            spec = expected.get(path.name, {})
            if spec.get("reject"):
                with self.assertRaises(PlaylistError) as ctx:
                    parse_playlist(text, base)
                self.assertIn("SAMPLE-AES", str(ctx.exception))
                continue

            playlist = parse_playlist(text, base)
            if spec.get("type") == "master" or isinstance(playlist, MasterPlaylist):
                self.assertIsInstance(playlist, MasterPlaylist)
                if "variant_count" in spec:
                    self.assertEqual(len(playlist.variants), spec["variant_count"])
                best = select_best_variant(playlist)
                if "chosen_bandwidth" in spec:
                    self.assertEqual(best.bandwidth, spec["chosen_bandwidth"])
                if "chosen_uri" in spec:
                    chosen = spec["chosen_uri"]
                    if chosen.startswith("/"):
                        self.assertEqual(best.uri, origin + chosen)
                    elif "://" in chosen:
                        self.assertEqual(best.uri, chosen)
                    else:
                        self.assertEqual(
                            best.uri, "https://playlist.example.com/vod/" + chosen
                        )
                continue

            self.assertIsInstance(playlist, MediaPlaylist)
            if "vod" in spec:
                self.assertEqual(playlist.has_endlist, bool(spec["vod"]))
            if "endlist" in spec:
                self.assertEqual(playlist.has_endlist, bool(spec["endlist"]))
            if "media_sequence" in spec:
                self.assertEqual(playlist.media_sequence, spec["media_sequence"])
            if "segment_count" in spec:
                self.assertEqual(len(playlist.segments), spec["segment_count"])
            if "map_uri" in spec:
                self.assertTrue(playlist.maps)
                self.assertTrue(playlist.maps[0].uri.endswith("/" + spec["map_uri"]))
                for seg in playlist.segments:
                    self.assertIsNotNone(seg.map)
                    self.assertEqual(seg.map.uri, playlist.maps[0].uri)

            segments_spec = spec.get("segments")
            if segments_spec and segments_spec and isinstance(segments_spec[0], str):
                for seg, raw_uri in zip(playlist.segments, segments_spec):
                    self.assertTrue(
                        seg.uri.endswith(raw_uri) or raw_uri in seg.uri,
                        "%s should resolve from %s" % (seg.uri, raw_uri),
                    )

            if spec.get("iv_from_media_sequence"):
                for seg, iv_hex in zip(playlist.segments, spec.get("ivs", [])):
                    self.assertEqual(seg.key.method, "AES-128")
                    self.assertEqual(seg.key.uri, spec.get("key_uri"))
                    self.assertIsNone(seg.key.iv)
                    self.assertEqual(
                        segment_iv(seg.key.iv, seg.media_sequence),
                        parse_iv_attribute(iv_hex),
                    )

            if spec.get("iv") and spec.get("method") == "AES-128":
                want_iv = parse_iv_attribute(spec["iv"])
                for seg in playlist.segments:
                    self.assertEqual(seg.key.method, "AES-128")
                    self.assertEqual(seg.key.iv, want_iv)
                    self.assertEqual(
                        segment_iv(seg.key.iv, seg.media_sequence), want_iv
                    )

            if segments_spec and isinstance(segments_spec[0], dict):
                for seg, item in zip(playlist.segments, segments_spec):
                    if "uri" in item:
                        self.assertTrue(seg.uri.endswith(item["uri"]))
                    if "method" in item:
                        method = seg.key.method if seg.key else "NONE"
                        self.assertEqual(method, item["method"])
                    if item.get("method") == "AES-128":
                        self.assertTrue(seg.key.uri.endswith(item["key_uri"]))
                        self.assertEqual(
                            segment_iv(seg.key.iv, seg.media_sequence),
                            parse_iv_attribute(item["iv"]),
                        )
                    if "length" in item:
                        self.assertEqual(
                            seg.resolved_byterange, (item["offset"], item["length"])
                        )


if __name__ == "__main__":
    unittest.main()
