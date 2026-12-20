package top.xuqingquan.m3u8downloader.hls;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Small HTTP helper used to inspect playlists, fetch AES keys, and download
 * initialization maps or byte-range segments.
 */
public final class HttpFetcher {
    public static final class Response {
        public final String finalUrl;
        public final byte[] body;

        public Response(String finalUrl, byte[] body) {
            this.finalUrl = finalUrl;
            this.body = body;
        }

        public String text() {
            try {
                return new String(body, "UTF-8");
            } catch (Exception e) {
                return new String(body);
            }
        }
    }

    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 30000;
    private static final int MAX_REDIRECTS = 8;
    private static final int MAX_ATTEMPTS = 3;

    private HttpFetcher() {
    }

    public static Response get(String url) throws HlsException {
        return get(url, null, null);
    }

    public static Response get(String url, Long rangeStart, Long rangeLength) throws HlsException {
        HlsException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                return getOnce(url, rangeStart, rangeLength);
            } catch (HlsException e) {
                last = e;
                if (attempt == MAX_ATTEMPTS) {
                    break;
                }
                try {
                    Thread.sleep(300L * attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
        throw last;
    }

    public static void downloadToFile(String url, File dest, Long rangeStart, Long rangeLength)
            throws HlsException {
        Response response = get(url, rangeStart, rangeLength);
        File parent = dest.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new HlsException("Unable to create directory " + parent);
        }
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(dest);
            out.write(response.body);
            out.flush();
        } catch (IOException e) {
            throw new HlsException("Unable to write " + dest, e);
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static Response getOnce(String url, Long rangeStart, Long rangeLength) throws HlsException {
        String current = url;
        HttpURLConnection connection = null;
        try {
            for (int redirect = 0; redirect <= MAX_REDIRECTS; redirect++) {
                connection = (HttpURLConnection) new URL(current).openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
                connection.setReadTimeout(READ_TIMEOUT_MS);
                connection.setRequestProperty("User-Agent", "M3U8Downloader-Android-Java");
                connection.setRequestProperty("Accept", "*/*");
                if (rangeStart != null && rangeLength != null) {
                    long end = rangeStart + rangeLength - 1;
                    connection.setRequestProperty("Range", "bytes=" + rangeStart + "-" + end);
                }
                int code = connection.getResponseCode();
                if (code == HttpURLConnection.HTTP_MOVED_PERM
                        || code == HttpURLConnection.HTTP_MOVED_TEMP
                        || code == HttpURLConnection.HTTP_SEE_OTHER
                        || code == 307
                        || code == 308) {
                    String location = connection.getHeaderField("Location");
                    connection.disconnect();
                    connection = null;
                    if (location == null || location.isEmpty()) {
                        throw new HlsException("Redirect without Location from " + current);
                    }
                    current = HlsUrlResolver.resolve(current, location);
                    continue;
                }
                if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                    throw new HlsException("HTTP " + code + " for " + current);
                }
                byte[] body = readFully(connection.getInputStream());
                if (rangeStart != null && rangeLength != null && code == HttpURLConnection.HTTP_OK) {
                    body = sliceRange(body, rangeStart, rangeLength);
                }
                String finalUrl = connection.getURL() != null ? connection.getURL().toString() : current;
                return new Response(finalUrl, body);
            }
            throw new HlsException("Too many redirects for " + url);
        } catch (HlsException e) {
            throw e;
        } catch (Exception e) {
            throw new HlsException("HTTP request failed for " + url, e);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static byte[] sliceRange(byte[] body, long rangeStart, long rangeLength) throws HlsException {
        if (rangeStart < 0 || rangeLength < 0) {
            throw new HlsException("Invalid byte range " + rangeStart + "+" + rangeLength);
        }
        long end = rangeStart + rangeLength;
        if (end > body.length) {
            throw new HlsException(
                    "Byte range " + rangeStart + "-" + (end - 1) + " exceeds response size " + body.length
            );
        }
        int start = (int) rangeStart;
        int length = (int) rangeLength;
        byte[] sliced = new byte[length];
        System.arraycopy(body, start, sliced, 0, length);
        return sliced;
    }

    private static byte[] readFully(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) >= 0) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }
}
