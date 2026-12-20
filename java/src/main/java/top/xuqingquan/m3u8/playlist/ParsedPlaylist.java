package top.xuqingquan.m3u8.playlist;

/**
 * Either a master or a media playlist.
 */
public final class ParsedPlaylist {
    private final MasterPlaylist master;
    private final MediaPlaylist media;

    private ParsedPlaylist(MasterPlaylist master, MediaPlaylist media) {
        this.master = master;
        this.media = media;
    }

    public static ParsedPlaylist master(MasterPlaylist master) {
        return new ParsedPlaylist(master, null);
    }

    public static ParsedPlaylist media(MediaPlaylist media) {
        return new ParsedPlaylist(null, media);
    }

    public boolean isMaster() {
        return master != null;
    }

    public boolean isMedia() {
        return media != null;
    }

    public MasterPlaylist getMaster() {
        return master;
    }

    public MediaPlaylist getMedia() {
        return media;
    }
}
