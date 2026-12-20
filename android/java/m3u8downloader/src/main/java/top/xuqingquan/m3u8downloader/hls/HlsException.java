package top.xuqingquan.m3u8downloader.hls;

/**
 * HLS playlist or decryption error.
 */
public class HlsException extends Exception {
    public HlsException(String message) {
        super(message);
    }

    public HlsException(String message, Throwable cause) {
        super(message, cause);
    }
}
