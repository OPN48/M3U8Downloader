package top.xuqingquan.m3u8.download;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import top.xuqingquan.m3u8.cli.CliOptions;
import top.xuqingquan.m3u8.crypto.Aes128;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalHlsDownloadTest {
    @TempDir
    Path tempDir;

    @Test
    void downloadsMasterAesAndMergesFromLocalServer() throws Exception {
        byte[] key = "0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
        byte[] plain0 = "SEGMENT-ZERO-DATA".getBytes(StandardCharsets.US_ASCII);
        byte[] plain1 = "SEGMENT-ONE-DATA!!".getBytes(StandardCharsets.US_ASCII);
        byte[] iv0 = Aes128.ivFromMediaSequence(0);
        byte[] iv1 = Aes128.ivFromMediaSequence(1);
        byte[] enc0 = Aes128.encrypt(plain0, key, iv0);
        byte[] enc1 = Aes128.encrypt(plain1, key, iv1);

        Map<String, byte[]> routes = new ConcurrentHashMap<String, byte[]>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        String origin = "http://127.0.0.1:" + port;

        String master = "#EXTM3U\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=1000\n"
                + "low.m3u8\n"
                + "#EXT-X-STREAM-INF:BANDWIDTH=5000\n"
                + "high.m3u8\n";
        String media = "#EXTM3U\n"
                + "#EXT-X-MEDIA-SEQUENCE:0\n"
                + "#EXT-X-KEY:METHOD=AES-128,URI=\"enc.key\"\n"
                + "#EXTINF:1,\n"
                + "seg0.ts\n"
                + "#EXTINF:1,\n"
                + "seg1.ts\n"
                + "#EXT-X-ENDLIST\n";
        routes.put("/master.m3u8", master.getBytes(StandardCharsets.UTF_8));
        routes.put("/high.m3u8", media.getBytes(StandardCharsets.UTF_8));
        routes.put("/low.m3u8", "#EXTM3U\n#EXTINF:1,\nmissing.ts\n#EXT-X-ENDLIST\n".getBytes(StandardCharsets.UTF_8));
        routes.put("/enc.key", key);
        routes.put("/seg0.ts", enc0);
        routes.put("/seg1.ts", enc1);

        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            byte[] body = routes.get(path);
            if (body == null) {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
                return;
            }
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            Path outDir = tempDir.resolve("out");
            CliOptions options = CliOptions.parse(new String[] {
                    "-u", origin + "/master.m3u8",
                    "-d", outDir.toString(),
                    "-n", "clip",
                    "-w", "2",
                    "--retries", "1"
            });
            Path result = new HlsDownloader(options).download();
            assertTrue(Files.isRegularFile(result));
            byte[] mergedPlain = concat(plain0, plain1);
            byte[] actual = Files.readAllBytes(result);
            if (result.getFileName().toString().endsWith(".mp4") && !java.util.Arrays.equals(actual, mergedPlain)) {
                // ffmpeg remux may rewrite the container; concatenated TS must still exist as parts.
                Path part0 = outDir.resolve("clip.parts").resolve("00000.ts");
                Path part1 = outDir.resolve("clip.parts").resolve("00001.ts");
                assertArrayEquals(plain0, Files.readAllBytes(part0));
                assertArrayEquals(plain1, Files.readAllBytes(part1));
            } else {
                assertArrayEquals(mergedPlain, actual);
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void downloadsMapAndByteRangesThenMerges() throws Exception {
        byte[] init = "MITNC-1.0".getBytes(StandardCharsets.US_ASCII);
        byte[] frag0 = "NOCL".getBytes(StandardCharsets.US_ASCII);
        byte[] frag1 = "AUDE".getBytes(StandardCharsets.US_ASCII);
        byte[] combined = concat(init, concat(frag0, frag1));
        String playlist = "#EXTM3U\n"
                + "#EXT-X-MAP:URI=\"media.mp4\",BYTERANGE=\"9@0\"\n"
                + "#EXTINF:1,\n"
                + "#EXT-X-BYTERANGE:4@9\n"
                + "media.mp4\n"
                + "#EXTINF:1,\n"
                + "#EXT-X-BYTERANGE:4\n"
                + "media.mp4\n"
                + "#EXT-X-ENDLIST\n";
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        String origin = "http://127.0.0.1:" + port;
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            byte[] body;
            if ("/index.m3u8".equals(path)) {
                body = playlist.getBytes(StandardCharsets.UTF_8);
            } else if ("/media.mp4".equals(path)) {
                body = combined;
            } else {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
                return;
            }
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            Path outDir = tempDir.resolve("fmp4");
            CliOptions options = CliOptions.parse(new String[] {
                    "-u", origin + "/index.m3u8",
                    "-d", outDir.toString(),
                    "-n", "movie",
                    "-w", "1",
                    "--retries", "1"
            });
            Path result = new HlsDownloader(options).download();
            assertTrue(Files.isRegularFile(result));
            Path mapFile = outDir.resolve("movie.parts").resolve("map_00000.mp4");
            Path seg0 = outDir.resolve("movie.parts").resolve("00000.mp4");
            Path seg1 = outDir.resolve("movie.parts").resolve("00001.mp4");
            assertArrayEquals(init, Files.readAllBytes(mapFile));
            assertArrayEquals(frag0, Files.readAllBytes(seg0));
            assertArrayEquals(frag1, Files.readAllBytes(seg1));
            if (!result.getFileName().toString().endsWith(".mp4")
                    || Files.size(result) == combined.length) {
                byte[] actual = Files.readAllBytes(result);
                if (actual.length == combined.length) {
                    assertArrayEquals(combined, actual);
                }
            }
        } finally {
            server.stop(0);
        }
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
