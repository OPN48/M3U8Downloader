package top.xuqingquan.m3u8downloader.hls;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class HlsUrlResolverTest {

    @Test
    public void resolvesAbsoluteHttpsAndHttp() throws Exception {
        String base = "https://origin.example.com/vod/index.m3u8";
        assertEquals(
                "https://cdn.example.com/hls/abs-https.ts",
                HlsUrlResolver.resolve(base, "https://cdn.example.com/hls/abs-https.ts")
        );
        assertEquals(
                "http://cdn.example.com/hls/abs-http.ts",
                HlsUrlResolver.resolve(base, "http://cdn.example.com/hls/abs-http.ts")
        );
    }

    @Test
    public void resolvesSchemeRelative() throws Exception {
        assertEquals(
                "https://cdn.example.com/seg.ts",
                HlsUrlResolver.resolve("https://origin.example.com/a/index.m3u8", "//cdn.example.com/seg.ts")
        );
        assertEquals(
                "http://cdn.example.com/seg.ts",
                HlsUrlResolver.resolve("http://origin.example.com/a/index.m3u8", "//cdn.example.com/seg.ts")
        );
    }

    @Test
    public void resolvesRootRelativeAgainstOriginIncludingPort() throws Exception {
        assertEquals(
                "https://origin.example.com:8443/media/root.ts",
                HlsUrlResolver.resolve(
                        "https://origin.example.com:8443/vod/path/index.m3u8",
                        "/media/root.ts"
                )
        );
        assertEquals(
                "https://origin.example.com/path/index.m3u8",
                HlsUrlResolver.resolve(
                        "https://origin.example.com/master/master_root_relative.m3u8",
                        "/path/index.m3u8"
                )
        );
    }

    @Test
    public void resolvesRelativePathAndQuery() throws Exception {
        String base = "https://origin.example.com:8443/vod/media_paths.m3u8?token=zzz";
        assertEquals(
                "https://origin.example.com:8443/vod/clips/rel.ts",
                HlsUrlResolver.resolve(base, "clips/rel.ts")
        );
        assertEquals(
                "https://origin.example.com:8443/vod/clips/query.ts?token=abc123&n=1",
                HlsUrlResolver.resolve(base, "clips/query.ts?token=abc123&n=1")
        );
    }

    @Test
    public void originIncludesNonDefaultPort() throws Exception {
        assertEquals(
                "http://example.com:8080",
                HlsUrlResolver.originOf("http://example.com:8080/hls/index.m3u8")
        );
        assertEquals(
                "https://example.com",
                HlsUrlResolver.originOf("https://example.com/hls/index.m3u8")
        );
    }

    @Test
    public void detectsM3u8UrlsWithQueryStrings() {
        assertTrue(HlsUrlResolver.isM3u8Url("https://cdn.example.com/a/index.m3u8"));
        assertTrue(HlsUrlResolver.isM3u8Url("https://cdn.example.com/a/index.m3u8?token=1"));
        assertTrue(HlsUrlResolver.isM3u8Url("https://cdn.example.com/a/INDEX.M3U8?x=1"));
        assertFalse(HlsUrlResolver.isM3u8Url("https://cdn.example.com/a/video.mp4"));
        assertFalse(HlsUrlResolver.isM3u8Url(null));
    }
}
