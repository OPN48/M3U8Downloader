package top.xuqingquan.m3u8.merge;

import top.xuqingquan.m3u8.playlist.MapInfo;
import top.xuqingquan.m3u8.playlist.MediaPlaylist;
import top.xuqingquan.m3u8.playlist.Segment;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Concatenate downloaded segments in playlist order. TS streams are joined byte-wise;
 * fMP4 output is MAP init + fragments. Optional ffmpeg remux is cross-platform.
 */
public final class SegmentMerger {
    private SegmentMerger() {
    }

    public static Path merge(MediaPlaylist playlist, List<Path> segmentFiles, List<Path> mapFiles, Path output)
            throws IOException {
        if (segmentFiles.size() != playlist.getSegments().size()) {
            throw new IOException("segment file count " + segmentFiles.size()
                    + " does not match playlist " + playlist.getSegments().size());
        }
        Files.createDirectories(output.getParent() == null ? Path.of(".") : output.getParent());
        try (OutputStream out = Files.newOutputStream(output, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            if (playlist.isFmp4()) {
                mergeFmp4(playlist, segmentFiles, mapFiles, out);
            } else {
                mergeTs(segmentFiles, out);
            }
        }
        return output;
    }

    public static void mergeTs(List<Path> segmentFiles, OutputStream out) throws IOException {
        for (Path file : segmentFiles) {
            copy(file, out);
        }
    }

    public static void mergeFmp4(MediaPlaylist playlist, List<Path> segmentFiles, List<Path> mapFiles, OutputStream out)
            throws IOException {
        String lastMapId = null;
        List<Segment> segments = playlist.getSegments();
        for (int i = 0; i < segments.size(); i++) {
            Segment segment = segments.get(i);
            MapInfo map = segment.getMap();
            if (map != null) {
                String id = map.identity();
                if (!id.equals(lastMapId)) {
                    Path mapFile = findMapFile(playlist, mapFiles, map);
                    copy(mapFile, out);
                    lastMapId = id;
                }
            }
            copy(segmentFiles.get(i), out);
        }
    }

    public static Path remuxWithFfmpegIfAvailable(Path input, Path mp4Output) {
        if (!ffmpegAvailable()) {
            return input;
        }
        try {
            Files.createDirectories(mp4Output.getParent() == null ? Path.of(".") : mp4Output.getParent());
            List<String> command = new ArrayList<String>();
            command.add("ffmpeg");
            command.add("-y");
            command.add("-i");
            command.add(input.toAbsolutePath().toString());
            command.add("-c");
            command.add("copy");
            command.add("-bsf:a");
            command.add("aac_adtstoasc");
            command.add(mp4Output.toAbsolutePath().toString());
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            Process process = pb.start();
            drain(process.getInputStream());
            boolean finished = process.waitFor(10, TimeUnit.MINUTES);
            if (!finished) {
                process.destroyForcibly();
                return input;
            }
            if (process.exitValue() == 0 && Files.isRegularFile(mp4Output) && Files.size(mp4Output) > 0) {
                return mp4Output;
            }
            // Retry without the AAC bitstream filter; fMP4/AAC-in-TS variants differ.
            List<String> fallback = new ArrayList<String>();
            fallback.add("ffmpeg");
            fallback.add("-y");
            fallback.add("-i");
            fallback.add(input.toAbsolutePath().toString());
            fallback.add("-c");
            fallback.add("copy");
            fallback.add(mp4Output.toAbsolutePath().toString());
            Process retry = new ProcessBuilder(fallback).redirectErrorStream(true).start();
            drain(retry.getInputStream());
            finished = retry.waitFor(10, TimeUnit.MINUTES);
            if (!finished) {
                retry.destroyForcibly();
                return input;
            }
            if (retry.exitValue() == 0 && Files.isRegularFile(mp4Output) && Files.size(mp4Output) > 0) {
                return mp4Output;
            }
        } catch (Exception ignored) {
            return input;
        }
        return input;
    }

    public static boolean ffmpegAvailable() {
        try {
            Process process = new ProcessBuilder("ffmpeg", "-version").redirectErrorStream(true).start();
            drain(process.getInputStream());
            boolean finished = process.waitFor(15, TimeUnit.SECONDS);
            return finished && process.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    public static String defaultMergedExtension(MediaPlaylist playlist) {
        return playlist.isFmp4() ? ".mp4" : ".ts";
    }

    public static String sanitizeName(String name) {
        if (name == null || name.trim().isEmpty()) {
            return "output";
        }
        String cleaned = name.trim().replaceAll("[\\\\/:*?\"<>|]", "_");
        String lower = cleaned.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".mp4") || lower.endsWith(".ts") || lower.endsWith(".m4s")) {
            int dot = cleaned.lastIndexOf('.');
            cleaned = cleaned.substring(0, dot);
        }
        return cleaned.isEmpty() ? "output" : cleaned;
    }

    private static Path findMapFile(MediaPlaylist playlist, List<Path> mapFiles, MapInfo map) throws IOException {
        List<MapInfo> maps = playlist.getMaps();
        for (int i = 0; i < maps.size(); i++) {
            if (maps.get(i).identity().equals(map.identity()) && i < mapFiles.size()) {
                return mapFiles.get(i);
            }
        }
        throw new IOException("missing downloaded MAP for " + map.getUri());
    }

    private static void copy(Path file, OutputStream out) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
        }
    }

    private static void drain(InputStream in) throws IOException {
        byte[] buf = new byte[4096];
        while (in.read(buf) >= 0) {
            // discard
        }
        in.close();
    }
}
