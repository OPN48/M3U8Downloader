package top.xuqingquan.m3u8.playlist;

import java.util.Arrays;
import java.util.Objects;

/**
 * Snapshot of the current {@code EXT-X-KEY} that applies to a segment or MAP.
 */
public final class KeyInfo {
    public enum Method {
        NONE,
        AES_128,
        SAMPLE_AES,
        OTHER
    }

    private final Method method;
    private final String methodName;
    private final String uri;
    private final String resolvedUri;
    private final byte[] iv;
    private final String keyFormat;

    public KeyInfo(Method method, String methodName, String uri, String resolvedUri, byte[] iv, String keyFormat) {
        this.method = method;
        this.methodName = methodName;
        this.uri = uri;
        this.resolvedUri = resolvedUri;
        this.iv = iv == null ? null : Arrays.copyOf(iv, iv.length);
        this.keyFormat = keyFormat;
    }

    public static KeyInfo none() {
        return new KeyInfo(Method.NONE, "NONE", null, null, null, "identity");
    }

    public Method getMethod() {
        return method;
    }

    public String getMethodName() {
        return methodName;
    }

    public String getUri() {
        return uri;
    }

    public String getResolvedUri() {
        return resolvedUri;
    }

    public byte[] getIv() {
        return iv == null ? null : Arrays.copyOf(iv, iv.length);
    }

    public boolean hasExplicitIv() {
        return iv != null;
    }

    public String getKeyFormat() {
        return keyFormat;
    }

    public boolean isEncrypted() {
        return method == Method.AES_128;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof KeyInfo)) {
            return false;
        }
        KeyInfo keyInfo = (KeyInfo) o;
        return method == keyInfo.method
                && Objects.equals(methodName, keyInfo.methodName)
                && Objects.equals(uri, keyInfo.uri)
                && Objects.equals(resolvedUri, keyInfo.resolvedUri)
                && Arrays.equals(iv, keyInfo.iv)
                && Objects.equals(keyFormat, keyInfo.keyFormat);
    }

    @Override
    public int hashCode() {
        int result = Objects.hash(method, methodName, uri, resolvedUri, keyFormat);
        result = 31 * result + Arrays.hashCode(iv);
        return result;
    }
}
