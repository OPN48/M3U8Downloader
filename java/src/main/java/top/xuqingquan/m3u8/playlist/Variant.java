package top.xuqingquan.m3u8.playlist;

/**
 * One {@code EXT-X-STREAM-INF} variant from a master playlist.
 */
public final class Variant {
    private final long bandwidth;
    private final String uri;
    private final String resolvedUri;
    private final String resolution;
    private final String codecs;

    public Variant(long bandwidth, String uri, String resolvedUri, String resolution, String codecs) {
        this.bandwidth = bandwidth;
        this.uri = uri;
        this.resolvedUri = resolvedUri;
        this.resolution = resolution;
        this.codecs = codecs;
    }

    public long getBandwidth() {
        return bandwidth;
    }

    public String getUri() {
        return uri;
    }

    public String getResolvedUri() {
        return resolvedUri;
    }

    public String getResolution() {
        return resolution;
    }

    public String getCodecs() {
        return codecs;
    }
}
