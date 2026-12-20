package top.xuqingquan.m3u8downloader;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

public final class Testdata {
    private Testdata() {
    }

    public static File dir() {
        File[] candidates = new File[]{
                new File("../../../testdata"),
                new File("../../testdata"),
                new File("../testdata"),
                new File("testdata"),
                new File("/Users/lk/vibe_projects/M3U8Downloader/testdata")
        };
        for (File candidate : candidates) {
            if (candidate.isDirectory() && new File(candidate, "media_simple.m3u8").isFile()) {
                return candidate;
            }
        }
        throw new AssertionError("Unable to locate testdata directory");
    }

    public static String read(String name) {
        File file = new File(dir(), name);
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) >= 0) {
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), "UTF-8");
        } catch (IOException e) {
            throw new AssertionError("Unable to read " + file, e);
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }
    }
}
