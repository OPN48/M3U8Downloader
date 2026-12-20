package top.xuqingquan.m3u8.playlist;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import top.xuqingquan.m3u8.TestSupport;
import top.xuqingquan.m3u8.crypto.Aes128;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlaylistParserTest {
    private static final String BASE = "https://example.com/hls/index.m3u8";

    @BeforeAll
    static void requireTestdata() {
        Assumptions.assumeTrue(TestSupport.testdataPresent(), "shared testdata/ is not present");
    }

    @Test
    void mediaSimple() throws Exception {
        MediaPlaylist media = PlaylistParser.parse(TestSupport.readTestdata("media_simple.m3u8"), BASE).getMedia();
        assertTrue(media.isVod());
        assertEquals(0L, media.getMediaSequence());
        assertEquals(3, media.getSegments().size());
        assertEquals("seg0.ts", media.getSegments().get(0).getUri());
        assertEquals("https://example.com/hls/seg0.ts", media.getSegments().get(0).getResolvedUri());
        assertEquals("seg2.ts", media.getSegments().get(2).getUri());
        assertEquals(KeyInfo.Method.NONE, media.getSegments().get(0).getKey().getMethod());
    }

    @Test
    void mediaPathsAndResolution() throws Exception {
        MediaPlaylist media = PlaylistParser.parse(TestSupport.readTestdata("media_paths.m3u8"), BASE).getMedia();
        assertEquals(10L, media.getMediaSequence());
        assertEquals(5, media.getSegments().size());
        assertEquals("https://example.com/hls/clips/rel.ts", media.getSegments().get(0).getResolvedUri());
        assertEquals("https://example.com/media/root.ts", media.getSegments().get(1).getResolvedUri());
        assertEquals("https://cdn.example.com/hls/abs-https.ts", media.getSegments().get(2).getResolvedUri());
        assertEquals("http://cdn.example.com/hls/abs-http.ts", media.getSegments().get(3).getResolvedUri());
        assertEquals("https://example.com/hls/clips/query.ts?token=abc123&n=1",
                media.getSegments().get(4).getResolvedUri());
        assertEquals(10L, media.getSegments().get(0).getMediaSequence());
        assertEquals(14L, media.getSegments().get(4).getMediaSequence());
    }

    @Test
    void masterHighestBandwidth() throws Exception {
        ParsedPlaylist parsed = PlaylistParser.parse(TestSupport.readTestdata("master.m3u8"), BASE);
        assertTrue(parsed.isMaster());
        MasterPlaylist master = parsed.getMaster();
        assertEquals(3, master.getVariants().size());
        Variant chosen = master.selectHighestBandwidth();
        assertEquals(2400000L, chosen.getBandwidth());
        assertEquals("high/index.m3u8", chosen.getUri());
        assertEquals("https://example.com/hls/high/index.m3u8", chosen.getResolvedUri());
    }

    @Test
    void masterRootRelative() throws Exception {
        MasterPlaylist master = PlaylistParser.parse(TestSupport.readTestdata("master_root_relative.m3u8"), BASE)
                .getMaster();
        Variant chosen = master.selectHighestBandwidth();
        assertEquals(1500000L, chosen.getBandwidth());
        assertEquals("/path/index.m3u8", chosen.getUri());
        assertEquals("https://example.com/path/index.m3u8", chosen.getResolvedUri());
    }

    @Test
    void aes128IvFromMediaSequence() throws Exception {
        MediaPlaylist media = PlaylistParser.parse(TestSupport.readTestdata("media_aes128_no_iv.m3u8"), BASE).getMedia();
        assertEquals(5L, media.getMediaSequence());
        assertEquals(3, media.getSegments().size());
        for (int i = 0; i < 3; i++) {
            Segment segment = media.getSegments().get(i);
            assertEquals(KeyInfo.Method.AES_128, segment.getKey().getMethod());
            assertEquals("https://example.com/keys/enc.key", segment.getKey().getUri());
            assertFalse(segment.getKey().hasExplicitIv());
            byte[] iv = Aes128.ivFromMediaSequence(segment.getMediaSequence());
            assertEquals("0x" + String.format("%032X", 5 + i), Aes128.toHex(iv));
        }
    }

    @Test
    void aes128ExplicitIv() throws Exception {
        MediaPlaylist media = PlaylistParser.parse(TestSupport.readTestdata("media_aes128_with_iv.m3u8"), BASE)
                .getMedia();
        assertEquals(2, media.getSegments().size());
        byte[] expected = Aes128.parseIv("0x0123456789ABCDEF0123456789ABCDEF");
        for (Segment segment : media.getSegments()) {
            assertTrue(segment.getKey().hasExplicitIv());
            assertEquals(Aes128.toHex(expected), Aes128.toHex(segment.getKey().getIv()));
            assertEquals("https://example.com/hls/enc.key", segment.getKey().getResolvedUri());
        }
    }

    @Test
    void aes128KeyRotationAndNone() throws Exception {
        MediaPlaylist media = PlaylistParser.parse(TestSupport.readTestdata("media_aes128_rotate.m3u8"), BASE)
                .getMedia();
        assertEquals(4, media.getSegments().size());

        Segment a = media.getSegments().get(0);
        assertEquals("a.ts", a.getUri());
        assertEquals(KeyInfo.Method.AES_128, a.getKey().getMethod());
        assertEquals("key1.bin", a.getKey().getUri());
        assertEquals("0x00000000000000000000000000000000", Aes128.toHex(Aes128.ivFromMediaSequence(a.getMediaSequence())));

        Segment b = media.getSegments().get(1);
        assertEquals("key1.bin", b.getKey().getUri());
        assertEquals("0x00000000000000000000000000000001", Aes128.toHex(Aes128.ivFromMediaSequence(b.getMediaSequence())));

        Segment c = media.getSegments().get(2);
        assertEquals("key2.bin", c.getKey().getUri());
        assertTrue(c.getKey().hasExplicitIv());
        assertEquals("0x00000000000000000000000000000001", Aes128.toHex(c.getKey().getIv()));

        Segment d = media.getSegments().get(3);
        assertEquals("d.ts", d.getUri());
        assertEquals(KeyInfo.Method.NONE, d.getKey().getMethod());
        assertFalse(d.getKey().isEncrypted());
    }

    @Test
    void mapFmp4() throws Exception {
        MediaPlaylist media = PlaylistParser.parse(TestSupport.readTestdata("media_map_fmp4.m3u8"), BASE).getMedia();
        assertTrue(media.hasMap());
        assertTrue(media.isFmp4());
        assertEquals("init.mp4", media.getMaps().get(0).getUri());
        assertEquals("https://example.com/hls/init.mp4", media.getMaps().get(0).getResolvedUri());
        assertEquals(3, media.getSegments().size());
        assertEquals("seg0.m4s", media.getSegments().get(0).getUri());
        assertEquals("init.mp4", media.getSegments().get(0).getMap().getUri());
        assertEquals("seg2.mp4", media.getSegments().get(2).getUri());
    }

    @Test
    void byterangeImplicitOffset() throws Exception {
        MediaPlaylist media = PlaylistParser.parse(TestSupport.readTestdata("media_byterange.m3u8"), BASE).getMedia();
        assertEquals(3, media.getSegments().size());

        Segment first = media.getSegments().get(0);
        assertEquals("file.ts", first.getUri());
        assertEquals(75232L, first.getByteRange().getLength());
        assertEquals(0L, first.getByteRange().resolvedOffset());

        Segment second = media.getSegments().get(1);
        assertEquals("file.ts", second.getUri());
        assertEquals(82112L, second.getByteRange().getLength());
        assertEquals(75232L, second.getByteRange().resolvedOffset());

        Segment third = media.getSegments().get(2);
        assertEquals("other.ts", third.getUri());
        assertEquals(69864L, third.getByteRange().getLength());
        assertEquals(200000L, third.getByteRange().resolvedOffset());
        assertEquals("bytes=200000-269863", third.getByteRange().toHttpRangeHeader());
    }

    @Test
    void sampleAesRejected() throws Exception {
        String content = TestSupport.readTestdata("media_sample_aes.m3u8");
        PlaylistException ex = assertThrows(PlaylistException.class, () -> PlaylistParser.parse(content, BASE));
        assertTrue(ex.getMessage().contains("SAMPLE-AES"));
    }

    @Test
    void livePlaylistWithoutEndlist() throws Exception {
        MediaPlaylist media = PlaylistParser.parse(TestSupport.readTestdata("media_live_no_endlist.m3u8"), BASE)
                .getMedia();
        assertFalse(media.hasEndList());
        assertFalse(media.isVod());
        assertEquals(100L, media.getMediaSequence());
        assertEquals(3, media.getSegments().size());
        assertEquals("live100.ts", media.getSegments().get(0).getUri());
        assertEquals(100L, media.getSegments().get(0).getMediaSequence());
        assertEquals(102L, media.getSegments().get(2).getMediaSequence());
    }

    @Test
    void nestedMasterInline() {
        String nested = "#EXTM3U\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=1000\n"
                + "child-master.m3u8\n";
        ParsedPlaylist parsed = PlaylistParser.parse(nested, "https://cdn.example.com/a/master.m3u8");
        assertTrue(parsed.isMaster());
        assertEquals("https://cdn.example.com/a/child-master.m3u8",
                parsed.getMaster().selectHighestBandwidth().getResolvedUri());
    }

    @Test
    void protocolRelativeUri() {
        String playlist = "#EXTM3U\n#EXTINF:1,\n//cdn.example.net/seg.ts?x=1\n#EXT-X-ENDLIST\n";
        MediaPlaylist media = PlaylistParser.parse(playlist, "https://example.com/hls/index.m3u8").getMedia();
        assertEquals("https://cdn.example.net/seg.ts?x=1", media.getSegments().get(0).getResolvedUri());
    }

    @Test
    void quotedCodecsAttribute() {
        String master = "#EXTM3U\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=800000,CODECS=\"avc1.4d401f,mp4a.40.2\"\n"
                + "low.m3u8\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=900000,CODECS=\"avc1.4d401f,mp4a.40.2\"\n"
                + "high.m3u8\n";
        MasterPlaylist parsed = PlaylistParser.parse(master, BASE).getMaster();
        assertEquals("high.m3u8", parsed.selectHighestBandwidth().getUri());
        assertEquals("avc1.4d401f,mp4a.40.2", parsed.selectHighestBandwidth().getCodecs());
    }
}
