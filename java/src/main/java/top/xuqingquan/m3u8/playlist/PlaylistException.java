package top.xuqingquan.m3u8.playlist;

/**
 * Raised when a playlist cannot be parsed or uses an unsupported HLS feature.
 */
public class PlaylistException extends RuntimeException {
    public PlaylistException(String message) {
        super(message);
    }

    public PlaylistException(String message, Throwable cause) {
        super(message, cause);
    }
}
