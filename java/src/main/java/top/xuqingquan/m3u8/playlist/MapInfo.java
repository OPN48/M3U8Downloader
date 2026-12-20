package top.xuqingquan.m3u8.playlist;

import java.util.Objects;

/**
 * {@code EXT-X-MAP} initialization section for fMP4 playlists.
 */
public final class MapInfo {
    private final String uri;
    private final String resolvedUri;
    private final ByteRange byteRange;
    private final KeyInfo key;
    private final long mediaSequence;

    public MapInfo(String uri, String resolvedUri, ByteRange byteRange, KeyInfo key, long mediaSequence) {
        this.uri = uri;
        this.resolvedUri = resolvedUri;
        this.byteRange = byteRange;
        this.key = key;
        this.mediaSequence = mediaSequence;
    }

    public String getUri() {
        return uri;
    }

    public String getResolvedUri() {
        return resolvedUri;
    }

    public ByteRange getByteRange() {
        return byteRange;
    }

    public KeyInfo getKey() {
        return key;
    }

    public long getMediaSequence() {
        return mediaSequence;
    }

    public String identity() {
        String range = byteRange == null ? "" : byteRange.toString();
        return resolvedUri + "|" + range;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof MapInfo)) {
            return false;
        }
        MapInfo mapInfo = (MapInfo) o;
        return mediaSequence == mapInfo.mediaSequence
                && Objects.equals(uri, mapInfo.uri)
                && Objects.equals(resolvedUri, mapInfo.resolvedUri)
                && Objects.equals(byteRange, mapInfo.byteRange)
                && Objects.equals(key, mapInfo.key);
    }

    @Override
    public int hashCode() {
        return Objects.hash(uri, resolvedUri, byteRange, key, mediaSequence);
    }
}
