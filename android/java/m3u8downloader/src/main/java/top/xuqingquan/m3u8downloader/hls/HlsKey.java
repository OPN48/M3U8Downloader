package top.xuqingquan.m3u8downloader.hls;

/**
 * EXT-X-KEY attributes that apply to following media segments.
 */
public final class HlsKey {
    public static final String METHOD_NONE = "NONE";
    public static final String METHOD_AES_128 = "AES-128";
    public static final String METHOD_SAMPLE_AES = "SAMPLE-AES";

    public final String method;
    public final String uri;
    public final String iv;
    public final String keyFormat;

    public HlsKey(String method, String uri, String iv, String keyFormat) {
        this.method = method;
        this.uri = uri;
        this.iv = iv;
        this.keyFormat = keyFormat;
    }

    public boolean isNone() {
        return method == null || METHOD_NONE.equalsIgnoreCase(method);
    }

    public boolean isAes128() {
        return METHOD_AES_128.equalsIgnoreCase(method);
    }

    public boolean isSampleAes() {
        return method != null && method.toUpperCase(java.util.Locale.US).startsWith("SAMPLE-AES");
    }
}
