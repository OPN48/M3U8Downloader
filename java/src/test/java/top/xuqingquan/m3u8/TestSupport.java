package top.xuqingquan.m3u8;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

public final class TestSupport {
    private TestSupport() {
    }

    public static Path findTestdata() {
        Path dir = Paths.get(System.getProperty("user.dir")).toAbsolutePath().normalize();
        for (int i = 0; i < 6 && dir != null; i++) {
            Path candidate = dir.resolve("testdata");
            if (Files.isDirectory(candidate) && Files.isRegularFile(candidate.resolve("media_simple.m3u8"))) {
                return candidate;
            }
            dir = dir.getParent();
        }
        Path fromModule = Paths.get("..", "testdata").toAbsolutePath().normalize();
        if (Files.isDirectory(fromModule)) {
            return fromModule;
        }
        return null;
    }

    public static String readTestdata(String name) throws IOException {
        Path dir = findTestdata();
        if (dir == null) {
            throw new IOException("testdata directory not found");
        }
        return Files.readString(dir.resolve(name), StandardCharsets.UTF_8);
    }

    public static boolean testdataPresent() {
        return findTestdata() != null;
    }
}
