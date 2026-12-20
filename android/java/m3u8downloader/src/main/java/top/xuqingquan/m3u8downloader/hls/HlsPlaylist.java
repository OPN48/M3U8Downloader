package top.xuqingquan.m3u8downloader.hls;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Parsed HLS playlist. Master playlists expose variants; media playlists expose segments.
 */
public final class HlsPlaylist {
    public enum Type {
        MASTER,
        MEDIA
    }

    public final Type type;
    public final String sourceUrl;
    public final boolean vod;
    public final boolean endList;
    public final long mediaSequence;
    public final List<HlsVariant> variants;
    public final HlsVariant chosenVariant;
    public final List<HlsSegment> segments;
    public final String mapUri;
    public final boolean hasByteRange;
    public final boolean encrypted;
    public final boolean sampleAes;

    public HlsPlaylist(
            Type type,
            String sourceUrl,
            boolean vod,
            boolean endList,
            long mediaSequence,
            List<HlsVariant> variants,
            HlsVariant chosenVariant,
            List<HlsSegment> segments,
            String mapUri,
            boolean hasByteRange,
            boolean encrypted,
            boolean sampleAes
    ) {
        this.type = type;
        this.sourceUrl = sourceUrl;
        this.vod = vod;
        this.endList = endList;
        this.mediaSequence = mediaSequence;
        this.variants = variants == null
                ? Collections.<HlsVariant>emptyList()
                : Collections.unmodifiableList(new ArrayList<HlsVariant>(variants));
        this.chosenVariant = chosenVariant;
        this.segments = segments == null
                ? Collections.<HlsSegment>emptyList()
                : Collections.unmodifiableList(new ArrayList<HlsSegment>(segments));
        this.mapUri = mapUri;
        this.hasByteRange = hasByteRange;
        this.encrypted = encrypted;
        this.sampleAes = sampleAes;
    }

    public boolean isMaster() {
        return type == Type.MASTER;
    }

    public boolean isMedia() {
        return type == Type.MEDIA;
    }
}
