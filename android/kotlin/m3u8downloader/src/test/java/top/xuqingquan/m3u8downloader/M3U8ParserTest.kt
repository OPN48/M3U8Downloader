package top.xuqingquan.m3u8downloader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class M3U8ParserTest {

    @Test
    fun mediaSimple_parsesThreeRelativeSegments() {
        val playlist = parseMedia("media_simple.m3u8", "https://example.com/vod/media_simple.m3u8")
        assertEquals(0L, playlist.mediaSequence)
        assertTrue(playlist.endList)
        assertTrue(playlist.isVod)
        assertEquals(3, playlist.segments.size)
        assertEquals("https://example.com/vod/seg0.ts", playlist.segments[0].resolvedUri)
        assertEquals("https://example.com/vod/seg1.ts", playlist.segments[1].resolvedUri)
        assertEquals("https://example.com/vod/seg2.ts", playlist.segments[2].resolvedUri)
        assertEquals(9.009, playlist.segments[0].duration, 0.0001)
        assertNull(playlist.segments[0].key)
    }

    @Test
    fun mediaPaths_resolvesRelativeRootAbsoluteAndQuery() {
        val base = "https://origin.example.com:8443/hls/vod/media_paths.m3u8"
        val playlist = parseMedia("media_paths.m3u8", base)
        assertEquals(10L, playlist.mediaSequence)
        assertEquals(5, playlist.segments.size)
        assertEquals(
            "https://origin.example.com:8443/hls/vod/clips/rel.ts",
            playlist.segments[0].resolvedUri
        )
        assertEquals(
            "https://origin.example.com:8443/media/root.ts",
            playlist.segments[1].resolvedUri
        )
        assertEquals(
            "https://cdn.example.com/hls/abs-https.ts",
            playlist.segments[2].resolvedUri
        )
        assertEquals(
            "http://cdn.example.com/hls/abs-http.ts",
            playlist.segments[3].resolvedUri
        )
        assertEquals(
            "https://origin.example.com:8443/hls/vod/clips/query.ts?token=abc123&n=1",
            playlist.segments[4].resolvedUri
        )
        assertEquals(10L, playlist.segments[0].mediaSequence)
        assertEquals(14L, playlist.segments[4].mediaSequence)
    }

    @Test
    fun master_selectsHighestBandwidth() {
        val playlist = M3U8Parser.parse(readTestdata("master.m3u8"), "https://example.com/hls/master.m3u8")
        assertTrue(playlist is MasterPlaylist)
        val master = playlist as MasterPlaylist
        assertEquals(3, master.variants.size)
        val chosen = master.selectHighestBandwidth()
        assertEquals(2400000L, chosen.bandwidth)
        assertEquals("high/index.m3u8", chosen.uri)
        assertEquals("https://example.com/hls/high/index.m3u8", chosen.resolvedUri)
    }

    @Test
    fun masterRootRelative_resolvesAgainstOriginAndKeepsPort() {
        val base = "https://example.com:9000/a/b/master_root_relative.m3u8"
        val playlist = M3U8Parser.parse(readTestdata("master_root_relative.m3u8"), base)
        val master = playlist as MasterPlaylist
        val chosen = master.selectHighestBandwidth()
        assertEquals(1500000L, chosen.bandwidth)
        assertEquals("/path/index.m3u8", chosen.uri)
        assertEquals("https://example.com:9000/path/index.m3u8", chosen.resolvedUri)
    }

    @Test
    fun nestedMaster_isDetectedAsMaster() {
        val nested = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=1000
            inner/master.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2000
            inner/high.m3u8
        """.trimIndent()
        val playlist = M3U8Parser.parse(nested, "https://example.com/nested.m3u8")
        assertTrue(playlist is MasterPlaylist)
        val chosen = (playlist as MasterPlaylist).selectHighestBandwidth()
        assertEquals("https://example.com/inner/high.m3u8", chosen.resolvedUri)
        assertTrue(M3U8Parser.isMasterPlaylist(nested))
    }

    @Test
    fun protocolRelativeUrl_usesPlaylistScheme() {
        val media = """
            #EXTM3U
            #EXT-X-TARGETDURATION:4
            #EXTINF:4.0,
            //cdn.example.com:8080/seg.ts?x=1
            #EXT-X-ENDLIST
        """.trimIndent()
        val playlist = M3U8Parser.parse(media, "https://example.com/live/index.m3u8") as MediaPlaylist
        assertEquals("https://cdn.example.com:8080/seg.ts?x=1", playlist.segments[0].resolvedUri)
    }

    @Test
    fun aes128WithoutIv_usesMediaSequence() {
        val playlist = parseMedia(
            "media_aes128_no_iv.m3u8",
            "https://example.com/enc/media_aes128_no_iv.m3u8"
        )
        assertEquals(5L, playlist.mediaSequence)
        assertEquals(3, playlist.segments.size)
        playlist.segments.forEachIndexed { index, segment ->
            assertNotNull(segment.key)
            assertEquals("AES-128", segment.key!!.method)
            assertEquals("https://example.com/keys/enc.key", segment.key!!.uri)
            assertNull(segment.key!!.iv)
            val expected = Aes128Decryptor.ivFromMediaSequence(5L + index)
            assertTrue(expected.contentEquals(segment.iv!!))
        }
        assertEquals("0x00000000000000000000000000000005", Aes128Decryptor.ivToHex(playlist.segments[0].iv!!))
        assertEquals("0x00000000000000000000000000000006", Aes128Decryptor.ivToHex(playlist.segments[1].iv!!))
        assertEquals("0x00000000000000000000000000000007", Aes128Decryptor.ivToHex(playlist.segments[2].iv!!))
    }

    @Test
    fun aes128WithIv_explicitIvWins() {
        val playlist = parseMedia(
            "media_aes128_with_iv.m3u8",
            "https://example.com/enc/media_aes128_with_iv.m3u8"
        )
        assertEquals(2, playlist.segments.size)
        val expected = Aes128Decryptor.parseIv("0x0123456789ABCDEF0123456789ABCDEF")
        for (segment in playlist.segments) {
            assertEquals("AES-128", segment.key!!.method)
            assertEquals("https://example.com/enc/enc.key", segment.key!!.uri)
            assertTrue(expected.contentEquals(segment.iv!!))
        }
    }

    @Test
    fun aes128Rotate_andMethodNone() {
        val playlist = parseMedia(
            "media_aes128_rotate.m3u8",
            "https://example.com/rot/media_aes128_rotate.m3u8"
        )
        assertEquals(4, playlist.segments.size)

        val a = playlist.segments[0]
        assertEquals("a.ts", a.uri)
        assertEquals("AES-128", a.key!!.method)
        assertEquals("https://example.com/rot/key1.bin", a.key!!.uri)
        assertEquals("0x00000000000000000000000000000000", Aes128Decryptor.ivToHex(a.iv!!))

        val b = playlist.segments[1]
        assertEquals("b.ts", b.uri)
        assertEquals("https://example.com/rot/key1.bin", b.key!!.uri)
        assertEquals("0x00000000000000000000000000000001", Aes128Decryptor.ivToHex(b.iv!!))

        val c = playlist.segments[2]
        assertEquals("c.ts", c.uri)
        assertEquals("https://example.com/rot/key2.bin", c.key!!.uri)
        assertEquals("0x00000000000000000000000000000001", Aes128Decryptor.ivToHex(c.iv!!))

        val d = playlist.segments[3]
        assertEquals("d.ts", d.uri)
        assertEquals("NONE", d.key!!.method)
        assertNull(d.iv)
    }

    @Test
    fun mapFmp4_recordsInitSegment() {
        val playlist = parseMedia(
            "media_map_fmp4.m3u8",
            "https://example.com/fmp4/media_map_fmp4.m3u8"
        )
        assertTrue(playlist.isFmp4)
        assertNotNull(playlist.map)
        assertEquals("https://example.com/fmp4/init.mp4", playlist.map!!.resolvedUri)
        assertEquals(3, playlist.segments.size)
        assertEquals("https://example.com/fmp4/seg0.m4s", playlist.segments[0].resolvedUri)
        assertEquals("https://example.com/fmp4/init.mp4", playlist.segments[0].map!!.resolvedUri)
        assertEquals("https://example.com/fmp4/seg2.mp4", playlist.segments[2].resolvedUri)
    }

    @Test
    fun byteRange_resolvesOmittedOffsetFromPreviousSubRange() {
        val playlist = parseMedia(
            "media_byterange.m3u8",
            "https://example.com/br/media_byterange.m3u8"
        )
        assertEquals(3, playlist.segments.size)
        assertEquals("https://example.com/br/file.ts", playlist.segments[0].resolvedUri)
        assertEquals(75232L, playlist.segments[0].byteRange!!.length)
        assertEquals(0L, playlist.segments[0].byteRange!!.offset)
        assertEquals("https://example.com/br/file.ts", playlist.segments[1].resolvedUri)
        assertEquals(82112L, playlist.segments[1].byteRange!!.length)
        assertEquals(75232L, playlist.segments[1].byteRange!!.offset)
        assertEquals("https://example.com/br/other.ts", playlist.segments[2].resolvedUri)
        assertEquals(69864L, playlist.segments[2].byteRange!!.length)
        assertEquals(200000L, playlist.segments[2].byteRange!!.offset)
    }

    @Test
    fun sampleAes_isRejected() {
        try {
            M3U8Parser.parse(
                readTestdata("media_sample_aes.m3u8"),
                "https://example.com/sample/media_sample_aes.m3u8"
            )
            fail("SAMPLE-AES playlist should be rejected")
        } catch (e: PlaylistException) {
            assertTrue(e.message!!.contains("SAMPLE-AES"))
        }
    }

    @Test
    fun livePlaylist_withoutEndlist() {
        val playlist = parseMedia(
            "media_live_no_endlist.m3u8",
            "https://example.com/live/media_live_no_endlist.m3u8"
        )
        assertFalse(playlist.endList)
        assertFalse(playlist.isVod)
        assertEquals(100L, playlist.mediaSequence)
        assertEquals(3, playlist.segments.size)
        assertEquals("https://example.com/live/live100.ts", playlist.segments[0].resolvedUri)
    }

    @Test
    fun m3u8Detection_ignoresQueryString() {
        assertTrue(M3U8Parser.isM3u8Url("https://cdn.example.com/hls/index.m3u8"))
        assertTrue(M3U8Parser.isM3u8Url("https://cdn.example.com/hls/index.m3u8?token=abc&n=1"))
        assertTrue(M3U8Parser.isM3u8Url("https://cdn.example.com/hls/index.M3U8?x=.mp4"))
        assertTrue(UrlResolver.isM3u8Url("http://host:8080/path/playlist.m3u8?sig=1"))
        assertFalse(M3U8Parser.isM3u8Url("https://cdn.example.com/video.mp4"))
        assertFalse(M3U8Parser.isM3u8Url("https://cdn.example.com/video.mp4?file=index.m3u8"))
        assertFalse(M3U8Parser.isM3u8Url("https://cdn.example.com/video.ts"))
    }

    private fun parseMedia(name: String, base: String): MediaPlaylist {
        val playlist = M3U8Parser.parse(readTestdata(name), base)
        assertTrue("$name should be a media playlist", playlist is MediaPlaylist)
        return playlist as MediaPlaylist
    }

    private fun readTestdata(name: String): String {
        val file = File(testdataDir(), name)
        assertTrue("missing testdata $name at ${file.absolutePath}", file.isFile)
        return file.readText()
    }

    private fun testdataDir(): File {
        var dir = File(System.getProperty("user.dir") ?: ".")
        repeat(8) {
            val candidate = File(dir, "testdata")
            if (candidate.isDirectory && File(candidate, "media_simple.m3u8").isFile) {
                return candidate
            }
            dir = dir.parentFile ?: return@repeat
        }
        val fallback = File("/Users/lk/vibe_projects/M3U8Downloader/testdata")
        if (fallback.isDirectory) {
            return fallback
        }
        throw AssertionError("testdata directory not found from ${System.getProperty("user.dir")}")
    }
}
