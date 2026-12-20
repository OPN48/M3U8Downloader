package top.xuqingquan.m3u8.playlist;

import top.xuqingquan.m3u8.crypto.Aes128;
import top.xuqingquan.m3u8.util.UrlResolver;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * RFC 8216 playlist parser for master and media playlists.
 */
public final class PlaylistParser {
    private PlaylistParser() {
    }

    public static ParsedPlaylist parse(String content, String baseUrl) {
        if (content == null) {
            throw new PlaylistException("playlist content is null");
        }
        String text = stripBom(content);
        if (!text.contains("#EXTM3U")) {
            throw new PlaylistException("not an M3U8 playlist: missing #EXTM3U");
        }
        if (isMasterPlaylist(text)) {
            return ParsedPlaylist.master(parseMaster(text, baseUrl));
        }
        return ParsedPlaylist.media(parseMedia(text, baseUrl));
    }

    public static MasterPlaylist parseMaster(String content, String baseUrl) {
        String text = stripBom(content);
        List<Variant> variants = new ArrayList<Variant>();
        String pendingInf = null;
        for (String rawLine : splitLines(text)) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                pendingInf = line.substring("#EXT-X-STREAM-INF:".length());
                continue;
            }
            if (line.startsWith("#")) {
                continue;
            }
            if (pendingInf != null) {
                Map<String, String> attrs = parseAttributes(pendingInf);
                long bandwidth = parseLong(attrs.get("BANDWIDTH"), 0L);
                String resolved = UrlResolver.resolve(baseUrl, line);
                variants.add(new Variant(bandwidth, line, resolved, attrs.get("RESOLUTION"), attrs.get("CODECS")));
                pendingInf = null;
            }
        }
        if (variants.isEmpty()) {
            throw new PlaylistException("master playlist has no playable EXT-X-STREAM-INF variants");
        }
        return new MasterPlaylist(baseUrl, variants);
    }

    public static MediaPlaylist parseMedia(String content, String baseUrl) {
        String text = stripBom(content);
        long mediaSequence = 0L;
        boolean endList = false;
        int targetDuration = 0;
        KeyInfo currentKey = KeyInfo.none();
        MapInfo currentMap = null;
        List<Segment> segments = new ArrayList<Segment>();
        List<MapInfo> maps = new ArrayList<MapInfo>();
        Map<String, Long> nextOffsetByUri = new HashMap<String, Long>();

        Double pendingDuration = null;
        String pendingTitle = "";
        ByteRange pendingRange = null;
        boolean pendingDiscontinuity = false;

        for (String rawLine : splitLines(text)) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                mediaSequence = parseLong(line.substring("#EXT-X-MEDIA-SEQUENCE:".length()).trim(), 0L);
                continue;
            }
            if (line.startsWith("#EXT-X-TARGETDURATION:")) {
                targetDuration = (int) parseLong(line.substring("#EXT-X-TARGETDURATION:".length()).trim(), 0L);
                continue;
            }
            if (line.equals("#EXT-X-ENDLIST") || line.startsWith("#EXT-X-ENDLIST:")) {
                endList = true;
                continue;
            }
            if (line.startsWith("#EXT-X-KEY:")) {
                currentKey = parseKey(line.substring("#EXT-X-KEY:".length()), baseUrl);
                if (currentKey.getMethod() == KeyInfo.Method.SAMPLE_AES) {
                    throw new PlaylistException("SAMPLE-AES encryption is not supported");
                }
                if (currentKey.getMethod() == KeyInfo.Method.OTHER) {
                    throw new PlaylistException("unsupported EXT-X-KEY METHOD=" + currentKey.getMethodName());
                }
                continue;
            }
            if (line.startsWith("#EXT-X-MAP:")) {
                currentMap = parseMap(line.substring("#EXT-X-MAP:".length()), baseUrl, currentKey,
                        mediaSequence + segments.size(), nextOffsetByUri);
                maps.add(currentMap);
                continue;
            }
            if (line.startsWith("#EXT-X-BYTERANGE:")) {
                pendingRange = ByteRange.parse(line.substring("#EXT-X-BYTERANGE:".length()).trim());
                continue;
            }
            if (line.equals("#EXT-X-DISCONTINUITY") || line.startsWith("#EXT-X-DISCONTINUITY:")) {
                pendingDiscontinuity = true;
                continue;
            }
            if (line.startsWith("#EXTINF:")) {
                String payload = line.substring("#EXTINF:".length());
                int comma = payload.indexOf(',');
                String durationText = comma < 0 ? payload.trim() : payload.substring(0, comma).trim();
                pendingTitle = comma < 0 ? "" : payload.substring(comma + 1);
                try {
                    pendingDuration = Double.parseDouble(durationText);
                } catch (NumberFormatException e) {
                    throw new PlaylistException("invalid EXTINF duration: " + line, e);
                }
                continue;
            }
            if (line.startsWith("#")) {
                continue;
            }

            String resolved = UrlResolver.resolve(baseUrl, line);
            ByteRange range = resolveByteRange(pendingRange, resolved, nextOffsetByUri);
            pendingRange = null;
            double duration = pendingDuration == null ? 0.0 : pendingDuration.doubleValue();
            String title = pendingTitle;
            pendingDuration = null;
            pendingTitle = "";
            long sequence = mediaSequence + segments.size();
            segments.add(new Segment(segments.size(), duration, title, line, resolved, sequence,
                    currentKey, range, currentMap, pendingDiscontinuity));
            pendingDiscontinuity = false;
        }

        if (segments.isEmpty()) {
            throw new PlaylistException("media playlist has no segments");
        }
        return new MediaPlaylist(baseUrl, mediaSequence, endList, targetDuration, segments, maps);
    }

    static boolean isMasterPlaylist(String text) {
        boolean streamInf = false;
        boolean extinf = false;
        for (String rawLine : splitLines(text)) {
            String line = rawLine.trim();
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                streamInf = true;
            } else if (line.startsWith("#EXTINF:")) {
                extinf = true;
            }
        }
        return streamInf && !extinf;
    }

    static Map<String, String> parseAttributes(String input) {
        Map<String, String> attrs = new LinkedHashMap<String, String>();
        if (input == null) {
            return attrs;
        }
        int i = 0;
        int n = input.length();
        while (i < n) {
            while (i < n && (input.charAt(i) == ',' || Character.isWhitespace(input.charAt(i)))) {
                i++;
            }
            if (i >= n) {
                break;
            }
            int eq = input.indexOf('=', i);
            if (eq < 0) {
                break;
            }
            String key = input.substring(i, eq).trim().toUpperCase(Locale.ROOT);
            i = eq + 1;
            String value;
            if (i < n && input.charAt(i) == '"') {
                i++;
                StringBuilder sb = new StringBuilder();
                while (i < n && input.charAt(i) != '"') {
                    sb.append(input.charAt(i));
                    i++;
                }
                if (i < n && input.charAt(i) == '"') {
                    i++;
                }
                value = sb.toString();
            } else {
                int comma = input.indexOf(',', i);
                if (comma < 0) {
                    value = input.substring(i).trim();
                    i = n;
                } else {
                    value = input.substring(i, comma).trim();
                    i = comma + 1;
                }
            }
            attrs.put(key, value);
        }
        return attrs;
    }

    private static KeyInfo parseKey(String attributeText, String baseUrl) {
        Map<String, String> attrs = parseAttributes(attributeText);
        String methodName = attrs.containsKey("METHOD") ? attrs.get("METHOD") : "NONE";
        String methodUpper = methodName.toUpperCase(Locale.ROOT);
        KeyInfo.Method method;
        if ("NONE".equals(methodUpper)) {
            method = KeyInfo.Method.NONE;
        } else if ("AES-128".equals(methodUpper)) {
            method = KeyInfo.Method.AES_128;
        } else if ("SAMPLE-AES".equals(methodUpper) || "SAMPLE-AES-CTR".equals(methodUpper)) {
            method = KeyInfo.Method.SAMPLE_AES;
        } else {
            method = KeyInfo.Method.OTHER;
        }
        String uri = attrs.get("URI");
        String resolved = uri == null ? null : UrlResolver.resolve(baseUrl, uri);
        byte[] iv = null;
        if (attrs.containsKey("IV")) {
            iv = Aes128.parseIv(attrs.get("IV"));
        }
        String keyFormat = attrs.containsKey("KEYFORMAT") ? attrs.get("KEYFORMAT") : "identity";
        if (method == KeyInfo.Method.AES_128 && uri == null) {
            throw new PlaylistException("EXT-X-KEY METHOD=AES-128 is missing URI");
        }
        return new KeyInfo(method, methodName, uri, resolved, iv, keyFormat);
    }

    private static MapInfo parseMap(String attributeText, String baseUrl, KeyInfo key, long mediaSequence,
                                    Map<String, Long> nextOffsetByUri) {
        Map<String, String> attrs = parseAttributes(attributeText);
        String uri = attrs.get("URI");
        if (uri == null || uri.isEmpty()) {
            throw new PlaylistException("EXT-X-MAP is missing URI");
        }
        String resolved = UrlResolver.resolve(baseUrl, uri);
        ByteRange range = null;
        if (attrs.containsKey("BYTERANGE")) {
            range = resolveByteRange(ByteRange.parse(attrs.get("BYTERANGE")), resolved, nextOffsetByUri);
        }
        return new MapInfo(uri, resolved, range, key, mediaSequence);
    }

    private static ByteRange resolveByteRange(ByteRange range, String resolvedUri, Map<String, Long> nextOffsetByUri) {
        if (range == null) {
            return null;
        }
        long offset;
        if (range.hasExplicitOffset()) {
            offset = range.getOffset();
        } else {
            Long previous = nextOffsetByUri.get(resolvedUri);
            offset = previous == null ? 0L : previous.longValue();
        }
        ByteRange resolved = range.withOffset(offset);
        nextOffsetByUri.put(resolvedUri, resolved.inclusiveEnd() + 1);
        return resolved;
    }

    private static List<String> splitLines(String text) {
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        String[] parts = normalized.split("\n", -1);
        List<String> lines = new ArrayList<String>(parts.length);
        for (String part : parts) {
            lines.add(part);
        }
        return lines;
    }

    private static String stripBom(String content) {
        if (content.startsWith("\uFEFF")) {
            return content.substring(1);
        }
        return content;
    }

    private static long parseLong(String raw, long fallback) {
        if (raw == null || raw.trim().isEmpty()) {
            return fallback;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
