package top.xuqingquan.m3u8.download;

import top.xuqingquan.m3u8.cli.CliOptions;
import top.xuqingquan.m3u8.crypto.Aes128;
import top.xuqingquan.m3u8.merge.SegmentMerger;
import top.xuqingquan.m3u8.playlist.KeyInfo;
import top.xuqingquan.m3u8.playlist.MapInfo;
import top.xuqingquan.m3u8.playlist.MasterPlaylist;
import top.xuqingquan.m3u8.playlist.MediaPlaylist;
import top.xuqingquan.m3u8.playlist.ParsedPlaylist;
import top.xuqingquan.m3u8.playlist.PlaylistException;
import top.xuqingquan.m3u8.playlist.PlaylistParser;
import top.xuqingquan.m3u8.playlist.Segment;
import top.xuqingquan.m3u8.playlist.Variant;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Fetch, decrypt, and merge an HLS VOD (or a live snapshot).
 */
public final class HlsDownloader {
    private static final int MAX_MASTER_DEPTH = 8;

    private final CliOptions options;
    private final HttpFetcher fetcher;

    public HlsDownloader(CliOptions options) {
        this.options = options;
        this.fetcher = new HttpFetcher(options.timeout(), options.getRetries(), options.headers());
    }

    public Path download() throws Exception {
        Path outputDir = Path.of(options.getDirectory()).toAbsolutePath().normalize();
        Files.createDirectories(outputDir);

        MediaPlaylist media = resolveMediaPlaylist(options.getUrl());
        if (!media.hasEndList()) {
            System.err.println("warning: playlist has no EXT-X-ENDLIST; downloading the current snapshot only");
        }

        String outputName = options.getName();
        if (outputName == null || outputName.trim().isEmpty()) {
            outputName = defaultNameFromUrl(options.getUrl());
        }
        outputName = SegmentMerger.sanitizeName(outputName);

        Path workDir = outputDir.resolve(outputName + ".parts");
        Files.createDirectories(workDir);

        Map<String, byte[]> keyCache = new ConcurrentHashMap<String, byte[]>();
        List<Path> mapFiles = downloadMaps(media, workDir, keyCache);
        List<Path> segmentFiles = downloadSegments(media, workDir, keyCache);

        String mergedExt = SegmentMerger.defaultMergedExtension(media);
        Path merged = outputDir.resolve(outputName + mergedExt);
        SegmentMerger.merge(media, segmentFiles, mapFiles, merged);
        System.out.println("merged: " + merged.toAbsolutePath());

        Path mp4 = outputDir.resolve(outputName + ".mp4");
        Path finalFile = merged;
        if (SegmentMerger.ffmpegAvailable()) {
            Path remuxed = SegmentMerger.remuxWithFfmpegIfAvailable(merged, mp4);
            if (!remuxed.equals(merged)) {
                finalFile = remuxed;
                System.out.println("remuxed: " + remuxed.toAbsolutePath());
                if (!merged.equals(mp4)) {
                    Files.deleteIfExists(merged);
                }
            } else {
                System.err.println("warning: ffmpeg remux failed; keeping " + merged.getFileName());
            }
        } else {
            System.err.println("note: ffmpeg not found; kept concatenated " + merged.getFileName());
        }
        return finalFile;
    }

    MediaPlaylist resolveMediaPlaylist(String startUrl) throws IOException {
        String url = startUrl;
        Set<String> seen = new HashSet<String>();
        for (int depth = 0; depth < MAX_MASTER_DEPTH; depth++) {
            if (!seen.add(url)) {
                throw new PlaylistException("playlist redirect loop at " + url);
            }
            System.out.println("fetch playlist: " + url);
            String text = fetcher.getText(url);
            ParsedPlaylist parsed = PlaylistParser.parse(text, url);
            if (parsed.isMedia()) {
                return parsed.getMedia();
            }
            MasterPlaylist master = parsed.getMaster();
            Variant chosen = master.selectHighestBandwidth();
            System.out.println("master playlist: selected BANDWIDTH=" + chosen.getBandwidth()
                    + " -> " + chosen.getResolvedUri());
            url = chosen.getResolvedUri();
        }
        throw new PlaylistException("exceeded nested master playlist depth");
    }

    private List<Path> downloadMaps(MediaPlaylist media, Path workDir, Map<String, byte[]> keyCache)
            throws Exception {
        List<Path> files = new ArrayList<Path>();
        List<MapInfo> maps = media.getMaps();
        for (int i = 0; i < maps.size(); i++) {
            MapInfo map = maps.get(i);
            Path dest = workDir.resolve(String.format(Locale.ROOT, "map_%05d%s", i, extensionOf(map.getUri(), ".mp4")));
            downloadObject(map.getResolvedUri(), dest, map.getByteRange(), map.getKey(), map.getMediaSequence(), keyCache);
            files.add(dest);
        }
        return files;
    }

    private List<Path> downloadSegments(MediaPlaylist media, Path workDir, Map<String, byte[]> keyCache)
            throws Exception {
        List<Segment> segments = media.getSegments();
        Path[] files = new Path[segments.size()];
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, options.getThreads()));
        AtomicInteger done = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<Future<?>>();
        try {
            for (final Segment segment : segments) {
                futures.add(pool.submit(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            Path dest = workDir.resolve(segmentFileName(segment));
                            downloadObject(segment.getResolvedUri(), dest, segment.getByteRange(),
                                    segment.getKey(), segment.getMediaSequence(), keyCache);
                            files[segment.getIndex()] = dest;
                            int n = done.incrementAndGet();
                            System.out.println("[" + n + "/" + segments.size() + "] " + dest.getFileName());
                        } catch (Exception e) {
                            throw new RuntimeException("segment " + segment.getIndex() + " failed: " + e.getMessage(), e);
                        }
                    }
                }));
            }
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }
        List<Path> ordered = new ArrayList<Path>(files.length);
        for (Path file : files) {
            if (file == null) {
                throw new IOException("missing downloaded segment");
            }
            ordered.add(file);
        }
        return ordered;
    }

    private void downloadObject(String url, Path dest, top.xuqingquan.m3u8.playlist.ByteRange range,
                                KeyInfo key, long mediaSequence, Map<String, byte[]> keyCache) throws Exception {
        if (Files.isRegularFile(dest) && Files.size(dest) > 0) {
            return;
        }
        IOException last = null;
        int attempts = options.getRetries() + 1;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                byte[] body = fetcher.getBytes(url, range);
                if (key != null && key.isEncrypted()) {
                    byte[] aesKey = loadKey(key, keyCache);
                    byte[] iv = key.hasExplicitIv() ? key.getIv() : Aes128.ivFromMediaSequence(mediaSequence);
                    body = Aes128.decrypt(body, aesKey, iv);
                }
                Path part = dest.resolveSibling(dest.getFileName().toString() + ".part");
                Files.write(part, body);
                try {
                    Files.move(part, dest, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException atomicFailed) {
                    Files.move(part, dest, StandardCopyOption.REPLACE_EXISTING);
                }
                return;
            } catch (IOException e) {
                last = e;
                if (attempt == attempts) {
                    break;
                }
                Thread.sleep(Math.min(2000L, 200L * attempt));
            }
        }
        throw last == null ? new IOException("failed to download " + url) : last;
    }

    private byte[] loadKey(KeyInfo key, Map<String, byte[]> keyCache) throws IOException {
        String uri = key.getResolvedUri();
        byte[] cached = keyCache.get(uri);
        if (cached != null) {
            return cached;
        }
        synchronized (keyCache) {
            cached = keyCache.get(uri);
            if (cached != null) {
                return cached;
            }
            byte[] raw = fetcher.getBytes(uri);
            byte[] checked = Aes128.requireKey(raw);
            keyCache.put(uri, checked);
            return checked;
        }
    }

    static String segmentFileName(Segment segment) {
        return String.format(Locale.ROOT, "%05d%s", segment.getIndex(), extensionOf(segment.getUri(), ".ts"));
    }

    static String extensionOf(String uri, String fallback) {
        String path = uri;
        int q = path.indexOf('?');
        if (q >= 0) {
            path = path.substring(0, q);
        }
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        String name = slash >= 0 ? path.substring(slash + 1) : path;
        int dot = name.lastIndexOf('.');
        if (dot > 0 && dot < name.length() - 1) {
            String ext = name.substring(dot).toLowerCase(Locale.ROOT);
            if (ext.length() <= 8) {
                return ext;
            }
        }
        return fallback;
    }

    static String defaultNameFromUrl(String url) {
        try {
            URI uri = URI.create(url);
            String path = uri.getPath();
            if (path == null || path.isEmpty() || "/".equals(path)) {
                return "output";
            }
            int slash = path.lastIndexOf('/');
            String name = slash >= 0 ? path.substring(slash + 1) : path;
            int dot = name.lastIndexOf('.');
            if (dot > 0) {
                name = name.substring(0, dot);
            }
            return name.isEmpty() ? "output" : name;
        } catch (Exception e) {
            return "output";
        }
    }
}
