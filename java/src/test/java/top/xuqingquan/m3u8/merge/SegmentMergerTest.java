package top.xuqingquan.m3u8.merge;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import top.xuqingquan.m3u8.playlist.MediaPlaylist;
import top.xuqingquan.m3u8.playlist.PlaylistParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class SegmentMergerTest {
    @TempDir
    Path tempDir;

    @Test
    void mergeTsInOrder() throws Exception {
        Path a = tempDir.resolve("00000.ts");
        Path b = tempDir.resolve("00001.ts");
        Path c = tempDir.resolve("00002.ts");
        Files.write(a, "AAA".getBytes(StandardCharsets.US_ASCII));
        Files.write(b, "BBB".getBytes(StandardCharsets.US_ASCII));
        Files.write(c, "CCC".getBytes(StandardCharsets.US_ASCII));

        String playlist = "#EXTM3U\n#EXTINF:1,\na.ts\n#EXTINF:1,\nb.ts\n#EXTINF:1,\nc.ts\n#EXT-X-ENDLIST\n";
        MediaPlaylist media = PlaylistParser.parse(playlist, "https://example.com/x.m3u8").getMedia();
        Path out = tempDir.resolve("merged.ts");
        SegmentMerger.merge(media, Arrays.asList(a, b, c), List.of(), out);
        assertEquals("AAABBBCCC", Files.readString(out, StandardCharsets.US_ASCII));
    }

    @Test
    void mergeFmp4InitThenFragments() throws Exception {
        Path init = tempDir.resolve("map_00000.mp4");
        Path s0 = tempDir.resolve("00000.m4s");
        Path s1 = tempDir.resolve("00001.m4s");
        Files.write(init, "INIT".getBytes(StandardCharsets.US_ASCII));
        Files.write(s0, "SEG0".getBytes(StandardCharsets.US_ASCII));
        Files.write(s1, "SEG1".getBytes(StandardCharsets.US_ASCII));

        String playlist = "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:1,\nseg0.m4s\n#EXTINF:1,\nseg1.m4s\n#EXT-X-ENDLIST\n";
        MediaPlaylist media = PlaylistParser.parse(playlist, "https://example.com/x.m3u8").getMedia();
        Path out = tempDir.resolve("merged.mp4");
        SegmentMerger.merge(media, Arrays.asList(s0, s1), List.of(init), out);
        assertArrayEquals("INITSEG0SEG1".getBytes(StandardCharsets.US_ASCII), Files.readAllBytes(out));
    }

    @Test
    void sanitizeNameStripsPathChars() {
        assertEquals("movie", SegmentMerger.sanitizeName("movie.mp4"));
        assertEquals("a_b", SegmentMerger.sanitizeName("a/b"));
    }
}
