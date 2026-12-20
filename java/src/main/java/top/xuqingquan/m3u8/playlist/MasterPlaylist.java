package top.xuqingquan.m3u8.playlist;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Parsed HLS master playlist.
 */
public final class MasterPlaylist {
    private final String baseUrl;
    private final List<Variant> variants;

    public MasterPlaylist(String baseUrl, List<Variant> variants) {
        this.baseUrl = baseUrl;
        this.variants = Collections.unmodifiableList(new ArrayList<Variant>(variants));
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public List<Variant> getVariants() {
        return variants;
    }

    /**
     * Highest {@code BANDWIDTH} variant. Ties keep the first listed variant.
     */
    public Variant selectHighestBandwidth() {
        if (variants.isEmpty()) {
            throw new PlaylistException("master playlist has no EXT-X-STREAM-INF variants");
        }
        Variant best = variants.get(0);
        for (int i = 1; i < variants.size(); i++) {
            Variant candidate = variants.get(i);
            if (candidate.getBandwidth() > best.getBandwidth()) {
                best = candidate;
            }
        }
        return best;
    }
}
