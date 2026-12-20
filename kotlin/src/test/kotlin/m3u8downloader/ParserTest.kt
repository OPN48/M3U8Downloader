package m3u8downloader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ParserTest {
    @Test
    fun mediaSimple() {
        val playlist = media("media_simple.m3u8")
        assertTrue(playlist.isVod)
        assertEquals(0L, playlist.mediaSequence)
        assertEquals(3, playlist.segments.size)
        assertEquals(listOf("seg0.ts", "seg1.ts", "seg2.ts"), playlist.segments.map { it.uri })
        assertEquals(9.009, playlist.segments[0].duration)
        assertEquals(3.003, playlist.segments[2].duration)
        playlist.segments.forEach { assertNull(it.key) }
    }

    @Test
    fun mediaPathsAndResolution() {
        val name = "media_paths.m3u8"
        val playlist = media(name)
        val base = Testdata.playlistUrl(name)
        assertEquals(10L, playlist.mediaSequence)
        assertEquals(5, playlist.segments.size)
        assertEquals(
            listOf(
                "clips/rel.ts",
                "/media/root.ts",
                "https://cdn.example.com/hls/abs-https.ts",
                "http://cdn.example.com/hls/abs-http.ts",
                "clips/query.ts?token=abc123&n=1",
            ),
            playlist.segments.map { it.uri },
        )
        assertEquals("https://example.com/hls/vod/clips/rel.ts", playlist.segments[0].resolvedUri)
        assertEquals("https://example.com/media/root.ts", playlist.segments[1].resolvedUri)
        assertEquals("https://cdn.example.com/hls/abs-https.ts", playlist.segments[2].resolvedUri)
        assertEquals("http://cdn.example.com/hls/abs-http.ts", playlist.segments[3].resolvedUri)
        assertEquals(
            "https://example.com/hls/vod/clips/query.ts?token=abc123&n=1",
            playlist.segments[4].resolvedUri,
        )
        assertEquals(10L, playlist.segments[0].mediaSequence)
        assertEquals(14L, playlist.segments[4].mediaSequence)
        assertEquals(base, playlist.sourceUrl)
    }

    @Test
    fun masterSelectsHighestBandwidth() {
        val playlist = PlaylistParser.parse(Testdata.read("master.m3u8"), Testdata.playlistUrl("master.m3u8"))
        assertTrue(playlist is MasterPlaylist)
        val master = playlist as MasterPlaylist
        assertEquals(3, master.variants.size)
        val chosen = master.selectHighestBandwidth()
        assertEquals(2400000L, chosen.bandwidth)
        assertEquals("high/index.m3u8", chosen.uri)
        assertEquals("https://example.com/hls/vod/high/index.m3u8", chosen.resolvedUri)
    }

    @Test
    fun masterRootRelativeResolution() {
        val url = "https://cdn.example.com/a/b/master.m3u8"
        val playlist = PlaylistParser.parse(Testdata.read("master_root_relative.m3u8"), url) as MasterPlaylist
        assertEquals(2, playlist.variants.size)
        val chosen = playlist.selectHighestBandwidth()
        assertEquals(1500000L, chosen.bandwidth)
        assertEquals("/path/index.m3u8", chosen.uri)
        assertEquals("https://cdn.example.com/path/index.m3u8", chosen.resolvedUri)
    }

    @Test
    fun aes128IvFromMediaSequence() {
        val playlist = media("media_aes128_no_iv.m3u8")
        assertEquals(5L, playlist.mediaSequence)
        assertEquals(3, playlist.segments.size)
        val expected = listOf(
            "0x00000000000000000000000000000005",
            "0x00000000000000000000000000000006",
            "0x00000000000000000000000000000007",
        )
        playlist.segments.forEachIndexed { index, segment ->
            val key = assertNotNull(segment.key)
            assertEquals("AES-128", key.method)
            assertEquals("https://example.com/keys/enc.key", key.uri)
            assertNull(key.iv)
            assertEquals(expected[index], Aes128.ivToHex(assertNotNull(segment.iv)))
        }
    }

    @Test
    fun aes128ExplicitIv() {
        val playlist = media("media_aes128_with_iv.m3u8")
        assertEquals(2, playlist.segments.size)
        playlist.segments.forEach { segment ->
            val key = assertNotNull(segment.key)
            assertEquals("AES-128", key.method)
            assertEquals("https://example.com/hls/vod/enc.key", key.uri)
            assertEquals(
                "0x0123456789ABCDEF0123456789ABCDEF",
                Aes128.ivToHex(assertNotNull(segment.iv)),
            )
        }
    }

    @Test
    fun aes128KeyRotationAndNone() {
        val playlist = media("media_aes128_rotate.m3u8")
        assertEquals(4, playlist.segments.size)
        val a = playlist.segments[0]
        val b = playlist.segments[1]
        val c = playlist.segments[2]
        val d = playlist.segments[3]
        assertEquals("https://example.com/hls/vod/key1.bin", a.key?.uri)
        assertEquals("0x00000000000000000000000000000000", Aes128.ivToHex(assertNotNull(a.iv)))
        assertEquals("https://example.com/hls/vod/key1.bin", b.key?.uri)
        assertEquals("0x00000000000000000000000000000001", Aes128.ivToHex(assertNotNull(b.iv)))
        assertEquals("https://example.com/hls/vod/key2.bin", c.key?.uri)
        assertEquals("0x00000000000000000000000000000001", Aes128.ivToHex(assertNotNull(c.iv)))
        assertEquals("NONE", d.key?.method)
        assertNull(d.iv)
    }

    @Test
    fun mapFmp4() {
        val playlist = media("media_map_fmp4.m3u8")
        val map = assertNotNull(playlist.map)
        assertEquals("init.mp4", map.uri)
        assertEquals("https://example.com/hls/vod/init.mp4", map.resolvedUri)
        assertEquals(listOf("seg0.m4s", "seg1.m4s", "seg2.mp4"), playlist.segments.map { it.uri })
        playlist.segments.forEach { assertEquals("init.mp4", it.map?.uri) }
        assertTrue(playlist.isFmp4)
        assertEquals(7, playlist.version)
    }

    @Test
    fun byterangeOffsets() {
        val playlist = media("media_byterange.m3u8")
        assertEquals(3, playlist.segments.size)
        assertEquals(ByteRange(75232, 0), playlist.segments[0].byteRange)
        assertEquals(ByteRange(82112, 75232), playlist.segments[1].byteRange)
        assertEquals(ByteRange(69864, 200000), playlist.segments[2].byteRange)
        assertEquals("file.ts", playlist.segments[0].uri)
        assertEquals("file.ts", playlist.segments[1].uri)
        assertEquals("other.ts", playlist.segments[2].uri)
        assertEquals("bytes=0-75231", playlist.segments[0].byteRange!!.rangeHeader())
        assertEquals("bytes=75232-157343", playlist.segments[1].byteRange!!.rangeHeader())
    }

    @Test
    fun sampleAesRejected() {
        val error = assertFailsWith<PlaylistException> {
            media("media_sample_aes.m3u8")
        }
        assertTrue(error.message!!.contains("SAMPLE-AES"))
    }

    @Test
    fun livePlaylistWithoutEndlist() {
        val playlist = media("media_live_no_endlist.m3u8")
        assertFalse(playlist.endList)
        assertFalse(playlist.isVod)
        assertEquals(100L, playlist.mediaSequence)
        assertEquals(listOf("live100.ts", "live101.ts", "live102.ts"), playlist.segments.map { it.uri })
        assertEquals(100L, playlist.segments[0].mediaSequence)
        assertEquals(102L, playlist.segments[2].mediaSequence)
    }

    @Test
    fun protocolRelativeAndQueryResolution() {
        assertEquals(
            "https://cdn.example.com/x.ts?sig=1",
            UrlResolver.resolve("https://example.com/hls/vod/index.m3u8", "//cdn.example.com/x.ts?sig=1"),
        )
        assertEquals(
            "http://cdn.example.com/x.ts",
            UrlResolver.resolve("http://example.com/hls/index.m3u8", "//cdn.example.com/x.ts"),
        )
        assertEquals(
            "https://example.com/media/root.ts",
            UrlResolver.resolve("https://example.com/hls/vod/index.m3u8?tok=1", "/media/root.ts"),
        )
    }

    @Test
    fun attributeParserKeepsQuotedCommas() {
        val attrs = PlaylistParser.parseAttributes(
            """METHOD=AES-128,URI="https://example.com/k?a=1,b=2",IV=0x01""",
        )
        assertEquals("AES-128", attrs["METHOD"])
        assertEquals("https://example.com/k?a=1,b=2", attrs["URI"])
        assertEquals("0x01", attrs["IV"])
    }

    private fun media(name: String): MediaPlaylist {
        val parsed = PlaylistParser.parse(Testdata.read(name), Testdata.playlistUrl(name))
        assertTrue(parsed is MediaPlaylist, "$name should parse as a media playlist")
        return parsed as MediaPlaylist
    }
}
