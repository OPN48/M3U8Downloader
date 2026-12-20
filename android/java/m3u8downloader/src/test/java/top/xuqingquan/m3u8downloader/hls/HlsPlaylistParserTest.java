package top.xuqingquan.m3u8downloader.hls;

import org.junit.Test;

import top.xuqingquan.m3u8downloader.Testdata;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class HlsPlaylistParserTest {

    @Test
    public void parsesSimpleMediaPlaylist() throws Exception {
        HlsPlaylist playlist = HlsPlaylistParser.parse(
                Testdata.read("media_simple.m3u8"),
                "https://example.com/hls/media_simple.m3u8"
        );
        assertTrue(playlist.isMedia());
        assertTrue(playlist.vod);
        assertEquals(0L, playlist.mediaSequence);
        assertEquals(3, playlist.segments.size());
        assertEquals("https://example.com/hls/seg0.ts", playlist.segments.get(0).resolvedUri);
        assertEquals("https://example.com/hls/seg2.ts", playlist.segments.get(2).resolvedUri);
        assertFalse(playlist.encrypted);
    }

    @Test
    public void resolvesMixedSegmentUriStyles() throws Exception {
        HlsPlaylist playlist = HlsPlaylistParser.parse(
                Testdata.read("media_paths.m3u8"),
                "https://origin.example.com:8443/vod/media_paths.m3u8"
        );
        assertEquals(10L, playlist.mediaSequence);
        assertEquals(5, playlist.segments.size());
        assertEquals("https://origin.example.com:8443/vod/clips/rel.ts", playlist.segments.get(0).resolvedUri);
        assertEquals("https://origin.example.com:8443/media/root.ts", playlist.segments.get(1).resolvedUri);
        assertEquals("https://cdn.example.com/hls/abs-https.ts", playlist.segments.get(2).resolvedUri);
        assertEquals("http://cdn.example.com/hls/abs-http.ts", playlist.segments.get(3).resolvedUri);
        assertEquals(
                "https://origin.example.com:8443/vod/clips/query.ts?token=abc123&n=1",
                playlist.segments.get(4).resolvedUri
        );
        assertEquals(10L, playlist.segments.get(0).mediaSequence);
        assertEquals(14L, playlist.segments.get(4).mediaSequence);
    }

    @Test
    public void choosesHighestBandwidthMasterVariant() throws Exception {
        HlsPlaylist playlist = HlsPlaylistParser.parse(
                Testdata.read("master.m3u8"),
                "https://example.com/hls/master.m3u8"
        );
        assertTrue(playlist.isMaster());
        assertEquals(3, playlist.variants.size());
        assertEquals(2400000L, playlist.chosenVariant.bandwidth);
        assertEquals("high/index.m3u8", playlist.chosenVariant.uri);
        assertEquals("https://example.com/hls/high/index.m3u8", playlist.chosenVariant.resolvedUri);
    }

    @Test
    public void resolvesRootRelativeMasterVariantAgainstOrigin() throws Exception {
        HlsPlaylist playlist = HlsPlaylistParser.parse(
                Testdata.read("master_root_relative.m3u8"),
                "https://example.com:9000/nested/master_root_relative.m3u8"
        );
        assertEquals(1500000L, playlist.chosenVariant.bandwidth);
        assertEquals("/path/index.m3u8", playlist.chosenVariant.uri);
        assertEquals("https://example.com:9000/path/index.m3u8", playlist.chosenVariant.resolvedUri);
    }

    @Test
    public void parsesAes128WithoutIvUsingMediaSequence() throws Exception {
        HlsPlaylist playlist = HlsPlaylistParser.parse(
                Testdata.read("media_aes128_no_iv.m3u8"),
                "https://example.com/hls/media_aes128_no_iv.m3u8"
        );
        assertTrue(playlist.encrypted);
        assertEquals(5L, playlist.mediaSequence);
        assertEquals(3, playlist.segments.size());
        assertEquals("AES-128", playlist.segments.get(0).key.method);
        assertEquals("https://example.com/keys/enc.key", playlist.segments.get(0).key.uri);
        assertNull(playlist.segments.get(0).key.iv);
        assertEquals(
                "00000000000000000000000000000005",
                Aes128Decryptor.toHex(Aes128Decryptor.ivForSegment(playlist.segments.get(0)))
        );
        assertEquals(
                "00000000000000000000000000000007",
                Aes128Decryptor.toHex(Aes128Decryptor.ivForSegment(playlist.segments.get(2)))
        );
    }

    @Test
    public void parsesAes128ExplicitIv() throws Exception {
        HlsPlaylist playlist = HlsPlaylistParser.parse(
                Testdata.read("media_aes128_with_iv.m3u8"),
                "https://example.com/hls/media_aes128_with_iv.m3u8"
        );
        assertEquals("enc.key", playlist.segments.get(0).key.uri);
        assertEquals(
                "https://example.com/hls/enc.key",
                HlsUrlResolver.resolve(playlist.sourceUrl, playlist.segments.get(0).key.uri)
        );
        String iv = "0123456789abcdef0123456789abcdef";
        assertEquals(iv, Aes128Decryptor.toHex(Aes128Decryptor.ivForSegment(playlist.segments.get(0))));
        assertEquals(iv, Aes128Decryptor.toHex(Aes128Decryptor.ivForSegment(playlist.segments.get(1))));
    }

    @Test
    public void parsesKeyRotationAndMethodNone() throws Exception {
        HlsPlaylist playlist = HlsPlaylistParser.parse(
                Testdata.read("media_aes128_rotate.m3u8"),
                "https://example.com/hls/media_aes128_rotate.m3u8"
        );
        assertEquals(4, playlist.segments.size());
        assertEquals("key1.bin", playlist.segments.get(0).key.uri);
        assertEquals("key1.bin", playlist.segments.get(1).key.uri);
        assertEquals(
                "00000000000000000000000000000000",
                Aes128Decryptor.toHex(Aes128Decryptor.ivForSegment(playlist.segments.get(0)))
        );
        assertEquals(
                "00000000000000000000000000000001",
                Aes128Decryptor.toHex(Aes128Decryptor.ivForSegment(playlist.segments.get(1)))
        );
        assertEquals("key2.bin", playlist.segments.get(2).key.uri);
        assertEquals(
                "00000000000000000000000000000001",
                Aes128Decryptor.toHex(Aes128Decryptor.ivForSegment(playlist.segments.get(2)))
        );
        assertTrue(playlist.segments.get(3).key.isNone());
        assertFalse(playlist.segments.get(3).isEncrypted());
    }

    @Test
    public void parsesFmp4Map() throws Exception {
        HlsPlaylist playlist = HlsPlaylistParser.parse(
                Testdata.read("media_map_fmp4.m3u8"),
                "https://example.com/hls/media_map_fmp4.m3u8"
        );
        assertEquals("init.mp4", playlist.mapUri);
        assertEquals(3, playlist.segments.size());
        assertEquals("https://example.com/hls/init.mp4", playlist.segments.get(0).resolvedMapUri);
        assertEquals("seg0.m4s", playlist.segments.get(0).uri);
        assertEquals("seg2.mp4", playlist.segments.get(2).uri);
    }

    @Test
    public void parsesMapByteRange() throws Exception {
        HlsPlaylist playlist = HlsPlaylistParser.parse(
                "#EXTM3U\n"
                        + "#EXT-X-MAP:URI=\"init.mp4\",BYTERANGE=\"720@0\"\n"
                        + "#EXTINF:1,\n"
                        + "seg0.m4s\n"
                        + "#EXT-X-ENDLIST\n",
                "https://example.com/hls/index.m3u8"
        );
        assertTrue(playlist.hasByteRange);
        assertEquals("https://example.com/hls/init.mp4", playlist.segments.get(0).resolvedMapUri);
        assertEquals(Long.valueOf(720L), playlist.segments.get(0).mapByteRangeLength);
        assertEquals(Long.valueOf(0L), playlist.segments.get(0).mapByteRangeOffset);
    }

    @Test
    public void parsesByteRangesIncludingImpliedOffset() throws Exception {
        HlsPlaylist playlist = HlsPlaylistParser.parse(
                Testdata.read("media_byterange.m3u8"),
                "https://example.com/hls/media_byterange.m3u8"
        );
        assertTrue(playlist.hasByteRange);
        assertEquals(Long.valueOf(75232L), playlist.segments.get(0).byteRangeLength);
        assertEquals(Long.valueOf(0L), playlist.segments.get(0).byteRangeOffset);
        assertEquals(Long.valueOf(82112L), playlist.segments.get(1).byteRangeLength);
        assertEquals(Long.valueOf(75232L), playlist.segments.get(1).byteRangeOffset);
        assertEquals(Long.valueOf(69864L), playlist.segments.get(2).byteRangeLength);
        assertEquals(Long.valueOf(200000L), playlist.segments.get(2).byteRangeOffset);
    }

    @Test
    public void rejectsSampleAes() throws Exception {
        try {
            HlsPlaylistParser.parse(
                    Testdata.read("media_sample_aes.m3u8"),
                    "https://example.com/hls/media_sample_aes.m3u8"
            );
            fail("SAMPLE-AES playlist should be rejected");
        } catch (HlsException e) {
            assertTrue(e.getMessage().contains("SAMPLE-AES"));
        }
    }

    @Test
    public void reportsLivePlaylistWithoutEndlist() throws Exception {
        HlsPlaylist playlist = HlsPlaylistParser.parse(
                Testdata.read("media_live_no_endlist.m3u8"),
                "https://example.com/hls/media_live_no_endlist.m3u8"
        );
        assertFalse(playlist.vod);
        assertFalse(playlist.endList);
        assertEquals(100L, playlist.mediaSequence);
        assertEquals(3, playlist.segments.size());
        assertEquals(100L, playlist.segments.get(0).mediaSequence);
    }
}
