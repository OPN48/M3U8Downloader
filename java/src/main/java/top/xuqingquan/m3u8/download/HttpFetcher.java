package top.xuqingquan.m3u8.download;

import top.xuqingquan.m3u8.playlist.ByteRange;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/**
 * HTTP GET helper with custom headers, timeout, and retries.
 */
public final class HttpFetcher {
    private final HttpClient client;
    private final Duration timeout;
    private final int retries;
    private final Map<String, String> headers;

    public HttpFetcher(Duration timeout, int retries, Map<String, String> headers) {
        this.timeout = timeout == null ? Duration.ofSeconds(30) : timeout;
        this.retries = Math.max(0, retries);
        this.headers = headers == null ? new LinkedHashMap<String, String>() : new LinkedHashMap<String, String>(headers);
        this.client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(this.timeout)
                .build();
    }

    public String getText(String url) throws IOException {
        byte[] body = getBytes(url, null);
        return new String(body, charsetFromHeaders());
    }

    public byte[] getBytes(String url) throws IOException {
        return getBytes(url, null);
    }

    public byte[] getBytes(String url, ByteRange range) throws IOException {
        IOException last = null;
        int attempts = retries + 1;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                return getBytesOnce(url, range);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted while fetching " + url, e);
            } catch (IOException e) {
                last = e;
                if (attempt == attempts || !isRetryable(e)) {
                    break;
                }
                sleepBackoff(attempt);
            }
        }
        throw last == null ? new IOException("failed to fetch " + url) : last;
    }

    private byte[] getBytesOnce(String url, ByteRange range) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(timeout)
                .GET();
        boolean hasUserAgent = false;
        boolean hasAccept = false;
        for (Map.Entry<String, String> header : headers.entrySet()) {
            builder.header(header.getKey(), header.getValue());
            String name = header.getKey().toLowerCase(Locale.ROOT);
            if ("user-agent".equals(name)) {
                hasUserAgent = true;
            }
            if ("accept".equals(name)) {
                hasAccept = true;
            }
        }
        if (!hasUserAgent) {
            builder.header("User-Agent", "M3U8Downloader-Java/1.0");
        }
        if (!hasAccept) {
            builder.header("Accept", "*/*");
        }
        if (range != null) {
            builder.header("Range", range.toHttpRangeHeader());
        }
        HttpResponse<byte[]> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
        int status = response.statusCode();
        if (range != null) {
            if (status != 200 && status != 206) {
                throw new HttpStatusException(url, status);
            }
        } else if (status < 200 || status >= 300) {
            throw new HttpStatusException(url, status);
        }
        byte[] body = response.body() == null ? new byte[0] : response.body();
        String encoding = firstHeader(response, "content-encoding");
        if (encoding != null) {
            body = decodeContentEncoding(body, encoding);
        }
        if (range != null && status == 200 && body.length > range.getLength()) {
            int from = (int) range.resolvedOffset();
            int to = (int) Math.min(body.length, range.resolvedOffset() + range.getLength());
            if (from >= 0 && from < body.length && to >= from) {
                byte[] slice = new byte[to - from];
                System.arraycopy(body, from, slice, 0, slice.length);
                return slice;
            }
        }
        return body;
    }

    private Charset charsetFromHeaders() {
        return StandardCharsets.UTF_8;
    }

    private static String firstHeader(HttpResponse<?> response, String name) {
        return response.headers().firstValue(name).orElse(null);
    }

    private static byte[] decodeContentEncoding(byte[] body, String encoding) throws IOException {
        String enc = encoding.toLowerCase(Locale.ROOT).trim();
        if (enc.isEmpty() || "identity".equals(enc)) {
            return body;
        }
        InputStream in;
        if ("gzip".equals(enc) || "x-gzip".equals(enc)) {
            in = new GZIPInputStream(new ByteArrayInputStream(body));
        } else if ("deflate".equals(enc)) {
            in = new InflaterInputStream(new ByteArrayInputStream(body));
        } else {
            return body;
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    private static boolean isRetryable(IOException e) {
        if (e instanceof HttpStatusException) {
            int status = ((HttpStatusException) e).getStatus();
            return status == 408 || status == 429 || status >= 500;
        }
        return true;
    }

    private static void sleepBackoff(int attempt) throws IOException {
        try {
            Thread.sleep(Math.min(2000L, 200L * attempt));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted during retry backoff", e);
        }
    }

    public static Map<String, String> parseHeaderList(List<String> rawHeaders) {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        if (rawHeaders == null) {
            return headers;
        }
        for (String raw : rawHeaders) {
            if (raw == null) {
                continue;
            }
            String item = raw.trim();
            if (item.isEmpty()) {
                continue;
            }
            int colon = item.indexOf(':');
            if (colon <= 0) {
                throw new IllegalArgumentException("header must be Name: Value, got: " + raw);
            }
            String name = item.substring(0, colon).trim();
            String value = item.substring(colon + 1).trim();
            headers.put(name, value);
        }
        return headers;
    }

    public static final class HttpStatusException extends IOException {
        private final int status;

        public HttpStatusException(String url, int status) {
            super("HTTP " + status + " for " + url);
            this.status = status;
        }

        public int getStatus() {
            return status;
        }
    }
}
