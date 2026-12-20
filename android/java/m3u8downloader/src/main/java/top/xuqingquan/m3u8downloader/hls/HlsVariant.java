package top.xuqingquan.m3u8downloader.hls;

/**
 * One EXT-X-STREAM-INF variant from a master playlist.
 */
public final class HlsVariant {
    public final long bandwidth;
    public final String uri;
    public final String resolvedUri;

    public HlsVariant(long bandwidth, String uri, String resolvedUri) {
        this.bandwidth = bandwidth;
        this.uri = uri;
        this.resolvedUri = resolvedUri;
    }
}
