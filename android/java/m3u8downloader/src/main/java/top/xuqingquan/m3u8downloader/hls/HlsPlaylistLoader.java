package top.xuqingquan.m3u8downloader.hls;

/**
 * Fetch and parse HLS playlists, following master variants with the highest BANDWIDTH.
 */
public final class HlsPlaylistLoader {
    public static final class LoadedPlaylist {
        public final String mediaUrl;
        public final HlsPlaylist mediaPlaylist;
        public final HlsPlaylist masterPlaylist;

        public LoadedPlaylist(String mediaUrl, HlsPlaylist mediaPlaylist, HlsPlaylist masterPlaylist) {
            this.mediaUrl = mediaUrl;
            this.mediaPlaylist = mediaPlaylist;
            this.masterPlaylist = masterPlaylist;
        }
    }

    private static final int MAX_MASTER_DEPTH = 5;

    private HlsPlaylistLoader() {
    }

    public static LoadedPlaylist loadMediaPlaylist(String url) throws HlsException {
        String current = url;
        HlsPlaylist master = null;
        for (int depth = 0; depth < MAX_MASTER_DEPTH; depth++) {
            HttpFetcher.Response response = HttpFetcher.get(current);
            String playlistUrl = response.finalUrl != null ? response.finalUrl : current;
            HlsPlaylist playlist = HlsPlaylistParser.parse(response.text(), playlistUrl);
            if (playlist.isMedia()) {
                return new LoadedPlaylist(playlistUrl, playlist, master);
            }
            master = playlist;
            if (playlist.chosenVariant == null) {
                throw new HlsException("Master playlist has no chosen variant: " + playlistUrl);
            }
            current = playlist.chosenVariant.resolvedUri;
        }
        throw new HlsException("Exceeded master playlist redirect depth for " + url);
    }
}
