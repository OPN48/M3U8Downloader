package top.xuqingquan.m3u8.util;

import java.net.URI;
import java.net.URISyntaxException;

/**
 * Resolve HLS URIs against a playlist URL.
 * Supports absolute, protocol-relative ({@code //}), root-relative ({@code /}), and relative references.
 * Query strings on the reference are preserved.
 */
public final class UrlResolver {
    private UrlResolver() {
    }

    public static String resolve(String baseUrl, String reference) {
        if (reference == null) {
            throw new IllegalArgumentException("URI reference is null");
        }
        String ref = reference.trim();
        if (ref.isEmpty()) {
            throw new IllegalArgumentException("URI reference is empty");
        }
        if (isAbsoluteHttp(ref)) {
            return ref;
        }
        if (baseUrl == null || baseUrl.trim().isEmpty()) {
            return ref;
        }
        String base = baseUrl.trim();
        try {
            if (ref.startsWith("//")) {
                URI baseUri = new URI(base);
                String scheme = baseUri.getScheme();
                if (scheme == null || scheme.isEmpty()) {
                    scheme = "https";
                }
                return scheme + ":" + ref;
            }
            URI resolved = new URI(base).resolve(ref);
            return resolved.toString();
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("cannot resolve URI '" + reference + "' against '" + baseUrl + "'", e);
        }
    }

    public static boolean isAbsoluteHttp(String uri) {
        String lower = uri.toLowerCase();
        return lower.startsWith("http://") || lower.startsWith("https://");
    }
}
