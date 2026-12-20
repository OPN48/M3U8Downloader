package top.xuqingquan.m3u8downloader.hls;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Parse HLS master and media playlists.
 */
public final class HlsPlaylistParser {

    private HlsPlaylistParser() {
    }

    public static HlsPlaylist parse(String content, String playlistUrl) throws HlsException {
        if (content == null) {
            throw new HlsException("Playlist content is null");
        }
        String text = stripBom(content).replace("\r\n", "\n").replace('\r', '\n');
        String[] rawLines = text.split("\n", -1);
        List<String> lines = new ArrayList<String>();
        for (int i = 0; i < rawLines.length; i++) {
            String line = rawLines[i].trim();
            if (!line.isEmpty()) {
                lines.add(line);
            }
        }
        if (lines.isEmpty() || !lines.get(0).toUpperCase(Locale.US).startsWith("#EXTM3U")) {
            throw new HlsException("Playlist is missing #EXTM3U");
        }

        boolean master = false;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).startsWith("#EXT-X-STREAM-INF")) {
                master = true;
                break;
            }
        }
        if (master) {
            return parseMaster(lines, playlistUrl);
        }
        return parseMedia(lines, playlistUrl);
    }

    private static HlsPlaylist parseMaster(List<String> lines, String playlistUrl) throws HlsException {
        List<HlsVariant> variants = new ArrayList<HlsVariant>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (!line.startsWith("#EXT-X-STREAM-INF")) {
                continue;
            }
            Map<String, String> attrs = parseAttributeList(attributeBody(line));
            String bandwidthValue = attrs.get("BANDWIDTH");
            if (bandwidthValue == null) {
                throw new HlsException("EXT-X-STREAM-INF is missing BANDWIDTH");
            }
            long bandwidth;
            try {
                bandwidth = Long.parseLong(bandwidthValue);
            } catch (NumberFormatException e) {
                throw new HlsException("Invalid BANDWIDTH: " + bandwidthValue, e);
            }
            String uri = attrs.get("URI");
            if (uri == null) {
                uri = nextUriLine(lines, i + 1);
            }
            if (uri == null) {
                throw new HlsException("EXT-X-STREAM-INF is missing a variant URI");
            }
            String resolved = playlistUrl == null ? uri : HlsUrlResolver.resolve(playlistUrl, uri);
            variants.add(new HlsVariant(bandwidth, uri, resolved));
        }
        if (variants.isEmpty()) {
            throw new HlsException("Master playlist has no variants");
        }
        HlsVariant chosen = variants.get(0);
        for (int i = 1; i < variants.size(); i++) {
            HlsVariant variant = variants.get(i);
            if (variant.bandwidth > chosen.bandwidth) {
                chosen = variant;
            }
        }
        return new HlsPlaylist(
                HlsPlaylist.Type.MASTER,
                playlistUrl,
                true,
                true,
                0L,
                variants,
                chosen,
                null,
                null,
                false,
                false,
                false
        );
    }

    private static HlsPlaylist parseMedia(List<String> lines, String playlistUrl) throws HlsException {
        long mediaSequence = 0L;
        boolean endList = false;
        HlsKey currentKey = null;
        String currentMapUri = null;
        String currentResolvedMapUri = null;
        Long currentMapRangeLength = null;
        Long currentMapRangeOffset = null;
        double pendingDuration = 0.0;
        Long pendingRangeLength = null;
        Long pendingRangeOffset = null;
        Map<String, Long> nextByteOffset = new LinkedHashMap<String, Long>();
        List<HlsSegment> segments = new ArrayList<HlsSegment>();
        boolean encrypted = false;
        boolean sampleAes = false;
        boolean hasByteRange = false;
        String firstMapUri = null;

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.startsWith("#EXT-X-MEDIA-SEQUENCE")) {
                mediaSequence = parseLongTag(line, "EXT-X-MEDIA-SEQUENCE");
            } else if (line.startsWith("#EXT-X-ENDLIST")) {
                endList = true;
            } else if (line.startsWith("#EXT-X-KEY")) {
                currentKey = parseKey(line);
                if (currentKey.isSampleAes()) {
                    sampleAes = true;
                }
            } else if (line.startsWith("#EXT-X-MAP")) {
                Map<String, String> attrs = parseAttributeList(attributeBody(line));
                currentMapUri = attrs.get("URI");
                if (currentMapUri == null) {
                    throw new HlsException("EXT-X-MAP is missing URI");
                }
                currentResolvedMapUri = playlistUrl == null
                        ? currentMapUri
                        : HlsUrlResolver.resolve(playlistUrl, currentMapUri);
                if (firstMapUri == null) {
                    firstMapUri = currentMapUri;
                }
                currentMapRangeLength = null;
                currentMapRangeOffset = null;
                if (attrs.containsKey("BYTERANGE")) {
                    long[] mapRange = parseByteRange(attrs.get("BYTERANGE"));
                    currentMapRangeLength = mapRange[0];
                    currentMapRangeOffset = mapRange[1] >= 0 ? mapRange[1] : 0L;
                    hasByteRange = true;
                }
            } else if (line.startsWith("#EXTINF")) {
                pendingDuration = parseDuration(line);
            } else if (line.startsWith("#EXT-X-BYTERANGE")) {
                long[] range = parseByteRange(attributeBody(line));
                pendingRangeLength = range[0];
                pendingRangeOffset = range[1] >= 0 ? range[1] : null;
                hasByteRange = true;
            } else if (line.startsWith("#")) {
                // Ignore other tags.
            } else {
                String uri = line;
                String resolved = playlistUrl == null ? uri : HlsUrlResolver.resolve(playlistUrl, uri);
                Long offset = pendingRangeOffset;
                if (pendingRangeLength != null && offset == null) {
                    Long previous = nextByteOffset.get(uri);
                    offset = previous == null ? 0L : previous;
                }
                if (pendingRangeLength != null) {
                    nextByteOffset.put(uri, offset + pendingRangeLength);
                }
                HlsKey keyForSegment = currentKey;
                if (keyForSegment != null && keyForSegment.isNone()) {
                    keyForSegment = currentKey;
                }
                if (keyForSegment != null && keyForSegment.isAes128()) {
                    encrypted = true;
                }
                if (keyForSegment != null && keyForSegment.isSampleAes()) {
                    sampleAes = true;
                }
                segments.add(new HlsSegment(
                        uri,
                        resolved,
                        pendingDuration,
                        mediaSequence + segments.size(),
                        keyForSegment,
                        currentMapUri,
                        currentResolvedMapUri,
                        currentMapRangeLength,
                        currentMapRangeOffset,
                        pendingRangeLength,
                        offset
                ));
                pendingDuration = 0.0;
                pendingRangeLength = null;
                pendingRangeOffset = null;
            }
        }

        if (sampleAes) {
            throw new HlsException("SAMPLE-AES encryption is not supported");
        }
        if (currentKey != null && !currentKey.isNone() && !currentKey.isAes128() && segments.isEmpty()) {
            throw new HlsException("Unsupported encryption METHOD=" + currentKey.method);
        }
        for (int i = 0; i < segments.size(); i++) {
            HlsKey key = segments.get(i).key;
            if (key != null && !key.isNone() && !key.isAes128()) {
                throw new HlsException("Unsupported encryption METHOD=" + key.method);
            }
        }
        if (segments.isEmpty()) {
            throw new HlsException("Media playlist has no segments");
        }
        return new HlsPlaylist(
                HlsPlaylist.Type.MEDIA,
                playlistUrl,
                endList,
                endList,
                mediaSequence,
                null,
                null,
                segments,
                firstMapUri,
                hasByteRange,
                encrypted,
                false
        );
    }

    static HlsKey parseKey(String line) throws HlsException {
        Map<String, String> attrs = parseAttributeList(attributeBody(line));
        String method = attrs.get("METHOD");
        if (method == null) {
            throw new HlsException("EXT-X-KEY is missing METHOD");
        }
        String uri = attrs.get("URI");
        String iv = attrs.get("IV");
        String keyFormat = attrs.get("KEYFORMAT");
        if (!HlsKey.METHOD_NONE.equalsIgnoreCase(method) && (uri == null || uri.isEmpty())) {
            throw new HlsException("EXT-X-KEY METHOD=" + method + " is missing URI");
        }
        return new HlsKey(method, uri, iv, keyFormat);
    }

    static Map<String, String> parseAttributeList(String body) throws HlsException {
        Map<String, String> attrs = new LinkedHashMap<String, String>();
        if (body == null || body.isEmpty()) {
            return attrs;
        }
        int i = 0;
        int n = body.length();
        while (i < n) {
            while (i < n && (body.charAt(i) == ',' || Character.isWhitespace(body.charAt(i)))) {
                i++;
            }
            if (i >= n) {
                break;
            }
            int eq = body.indexOf('=', i);
            if (eq < 0) {
                throw new HlsException("Invalid attribute list: " + body);
            }
            String name = body.substring(i, eq).trim().toUpperCase(Locale.US);
            i = eq + 1;
            String value;
            if (i < n && body.charAt(i) == '"') {
                int end = i + 1;
                StringBuilder quoted = new StringBuilder();
                while (end < n) {
                    char c = body.charAt(end);
                    if (c == '"') {
                        break;
                    }
                    quoted.append(c);
                    end++;
                }
                if (end >= n || body.charAt(end) != '"') {
                    throw new HlsException("Unterminated quoted attribute: " + name);
                }
                value = quoted.toString();
                i = end + 1;
            } else {
                int comma = body.indexOf(',', i);
                if (comma < 0) {
                    value = body.substring(i).trim();
                    i = n;
                } else {
                    value = body.substring(i, comma).trim();
                    i = comma;
                }
            }
            attrs.put(name, value);
        }
        return attrs;
    }

    private static String attributeBody(String line) {
        int colon = line.indexOf(':');
        if (colon < 0 || colon == line.length() - 1) {
            return "";
        }
        return line.substring(colon + 1).trim();
    }

    private static String nextUriLine(List<String> lines, int start) {
        for (int i = start; i < lines.size(); i++) {
            String line = lines.get(i);
            if (!line.startsWith("#")) {
                return line;
            }
        }
        return null;
    }

    private static long parseLongTag(String line, String name) throws HlsException {
        String body = attributeBody(line);
        try {
            return Long.parseLong(body);
        } catch (NumberFormatException e) {
            throw new HlsException("Invalid " + name + ": " + body, e);
        }
    }

    private static double parseDuration(String line) throws HlsException {
        String body = attributeBody(line);
        int comma = body.indexOf(',');
        String number = comma >= 0 ? body.substring(0, comma) : body;
        try {
            return Double.parseDouble(number.trim());
        } catch (NumberFormatException e) {
            throw new HlsException("Invalid EXTINF duration: " + body, e);
        }
    }

    private static long[] parseByteRange(String body) throws HlsException {
        String value = body;
        int at = value.indexOf('@');
        try {
            if (at < 0) {
                return new long[]{Long.parseLong(value.trim()), -1L};
            }
            long length = Long.parseLong(value.substring(0, at).trim());
            long offset = Long.parseLong(value.substring(at + 1).trim());
            return new long[]{length, offset};
        } catch (NumberFormatException e) {
            throw new HlsException("Invalid EXT-X-BYTERANGE: " + body, e);
        }
    }

    private static String stripBom(String content) {
        if (content.startsWith("\uFEFF")) {
            return content.substring(1);
        }
        return content;
    }
}
