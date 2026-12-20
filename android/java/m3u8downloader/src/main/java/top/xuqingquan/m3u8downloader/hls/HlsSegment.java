package top.xuqingquan.m3u8downloader.hls;

/**
 * One media segment from a media playlist.
 */
public final class HlsSegment {
    public final String uri;
    public final String resolvedUri;
    public final double duration;
    public final long mediaSequence;
    public final HlsKey key;
    public final String mapUri;
    public final String resolvedMapUri;
    public final Long mapByteRangeLength;
    public final Long mapByteRangeOffset;
    public final Long byteRangeLength;
    public final Long byteRangeOffset;

    public HlsSegment(
            String uri,
            String resolvedUri,
            double duration,
            long mediaSequence,
            HlsKey key,
            String mapUri,
            String resolvedMapUri,
            Long byteRangeLength,
            Long byteRangeOffset
    ) {
        this(
                uri,
                resolvedUri,
                duration,
                mediaSequence,
                key,
                mapUri,
                resolvedMapUri,
                null,
                null,
                byteRangeLength,
                byteRangeOffset
        );
    }

    public HlsSegment(
            String uri,
            String resolvedUri,
            double duration,
            long mediaSequence,
            HlsKey key,
            String mapUri,
            String resolvedMapUri,
            Long mapByteRangeLength,
            Long mapByteRangeOffset,
            Long byteRangeLength,
            Long byteRangeOffset
    ) {
        this.uri = uri;
        this.resolvedUri = resolvedUri;
        this.duration = duration;
        this.mediaSequence = mediaSequence;
        this.key = key;
        this.mapUri = mapUri;
        this.resolvedMapUri = resolvedMapUri;
        this.mapByteRangeLength = mapByteRangeLength;
        this.mapByteRangeOffset = mapByteRangeOffset;
        this.byteRangeLength = byteRangeLength;
        this.byteRangeOffset = byteRangeOffset;
    }

    public boolean hasByteRange() {
        return byteRangeLength != null;
    }

    public boolean isEncrypted() {
        return key != null && key.isAes128();
    }
}
