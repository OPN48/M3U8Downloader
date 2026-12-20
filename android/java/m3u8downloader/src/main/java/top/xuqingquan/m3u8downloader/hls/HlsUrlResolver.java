package top.xuqingquan.m3u8downloader.hls;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/**
 * Resolve HLS playlist and segment URIs against a base playlist URL.
 *
 * Rules:
 * - Absolute http/https URIs are used as-is.
 * - Scheme-relative URIs ({@code //host/path}) inherit the base scheme.
 * - Root-relative URIs ({@code /path}) resolve against scheme://host[:port].
 * - Other relative URIs resolve against the playlist URL (query on the base is ignored).
 */
public final class HlsUrlResolver {

    private HlsUrlResolver() {
    }

    public static boolean isM3u8Url(String url) {
        if (url == null) {
            return false;
        }
        String trimmed = url.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        String path = stripQueryAndFragment(trimmed).toLowerCase(Locale.US);
        if (path.endsWith(".m3u8") || path.contains(".m3u8")) {
            return true;
        }
        return trimmed.toLowerCase(Locale.US).contains(".m3u8");
    }

    public static String resolve(String baseUrl, String reference) throws HlsException {
        if (reference == null) {
            throw new HlsException("URI reference is null");
        }
        String ref = reference.trim();
        if (ref.isEmpty()) {
            throw new HlsException("URI reference is empty");
        }
        if (isAbsoluteHttpUrl(ref)) {
            return ref;
        }
        if (baseUrl == null || baseUrl.trim().isEmpty()) {
            throw new HlsException("Base URL is empty");
        }
        URI base = parseUri(baseUrl.trim(), "base URL");
        if (ref.startsWith("//")) {
            String scheme = base.getScheme();
            if (scheme == null || scheme.isEmpty()) {
                throw new HlsException("Base URL has no scheme: " + baseUrl);
            }
            return scheme + ":" + ref;
        }
        try {
            URI resolved = base.resolve(ref);
            if (resolved.getScheme() == null) {
                throw new HlsException("Resolved URI has no scheme: " + resolved);
            }
            return resolved.toString();
        } catch (IllegalArgumentException e) {
            throw new HlsException("Unable to resolve '" + reference + "' against '" + baseUrl + "'", e);
        }
    }

    public static String originOf(String url) throws HlsException {
        URI uri = parseUri(url, "URL");
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null || host == null) {
            throw new HlsException("URL is missing scheme or host: " + url);
        }
        StringBuilder origin = new StringBuilder();
        origin.append(scheme).append("://").append(host);
        int port = uri.getPort();
        if (port != -1) {
            origin.append(':').append(port);
        }
        return origin.toString();
    }

    private static boolean isAbsoluteHttpUrl(String value) {
        String lower = value.toLowerCase(Locale.US);
        return lower.startsWith("http://") || lower.startsWith("https://");
    }

    private static String stripQueryAndFragment(String url) {
        int end = url.length();
        int query = url.indexOf('?');
        int fragment = url.indexOf('#');
        if (query >= 0) {
            end = Math.min(end, query);
        }
        if (fragment >= 0) {
            end = Math.min(end, fragment);
        }
        return url.substring(0, end);
    }

    private static URI parseUri(String value, String label) throws HlsException {
        try {
            return new URI(value);
        } catch (URISyntaxException e) {
            throw new HlsException("Invalid " + label + ": " + value, e);
        }
    }
}
