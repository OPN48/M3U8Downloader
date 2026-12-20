package top.xuqingquan.m3u8.playlist;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Parsed HLS media playlist.
 */
public final class MediaPlaylist {
    private final String baseUrl;
    private final long mediaSequence;
    private final boolean endList;
    private final int targetDuration;
    private final List<Segment> segments;
    private final List<MapInfo> maps;

    public MediaPlaylist(String baseUrl, long mediaSequence, boolean endList, int targetDuration,
                         List<Segment> segments, List<MapInfo> maps) {
        this.baseUrl = baseUrl;
        this.mediaSequence = mediaSequence;
        this.endList = endList;
        this.targetDuration = targetDuration;
        this.segments = Collections.unmodifiableList(new ArrayList<Segment>(segments));
        this.maps = Collections.unmodifiableList(new ArrayList<MapInfo>(maps));
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public long getMediaSequence() {
        return mediaSequence;
    }

    public boolean hasEndList() {
        return endList;
    }

    public boolean isVod() {
        return endList;
    }

    public int getTargetDuration() {
        return targetDuration;
    }

    public List<Segment> getSegments() {
        return segments;
    }

    public List<MapInfo> getMaps() {
        return maps;
    }

    public boolean hasMap() {
        return !maps.isEmpty();
    }

    public boolean isFmp4() {
        if (hasMap()) {
            return true;
        }
        for (Segment segment : segments) {
            String uri = segment.getUri().toLowerCase();
            int q = uri.indexOf('?');
            if (q >= 0) {
                uri = uri.substring(0, q);
            }
            if (uri.endsWith(".m4s") || uri.endsWith(".mp4") || uri.endsWith(".cmfv") || uri.endsWith(".cmfa")) {
                return true;
            }
        }
        return false;
    }
}
