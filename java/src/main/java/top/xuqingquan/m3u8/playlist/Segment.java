package top.xuqingquan.m3u8.playlist;

/**
 * One media segment listed in a media playlist.
 */
public final class Segment {
    private final int index;
    private final double duration;
    private final String title;
    private final String uri;
    private final String resolvedUri;
    private final long mediaSequence;
    private final KeyInfo key;
    private final ByteRange byteRange;
    private final MapInfo map;
    private final boolean discontinuity;

    public Segment(int index, double duration, String title, String uri, String resolvedUri,
                   long mediaSequence, KeyInfo key, ByteRange byteRange, MapInfo map, boolean discontinuity) {
        this.index = index;
        this.duration = duration;
        this.title = title;
        this.uri = uri;
        this.resolvedUri = resolvedUri;
        this.mediaSequence = mediaSequence;
        this.key = key;
        this.byteRange = byteRange;
        this.map = map;
        this.discontinuity = discontinuity;
    }

    public int getIndex() {
        return index;
    }

    public double getDuration() {
        return duration;
    }

    public String getTitle() {
        return title;
    }

    public String getUri() {
        return uri;
    }

    public String getResolvedUri() {
        return resolvedUri;
    }

    public long getMediaSequence() {
        return mediaSequence;
    }

    public KeyInfo getKey() {
        return key;
    }

    public ByteRange getByteRange() {
        return byteRange;
    }

    public MapInfo getMap() {
        return map;
    }

    public boolean isDiscontinuity() {
        return discontinuity;
    }
}
