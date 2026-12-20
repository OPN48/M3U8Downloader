package top.xuqingquan.m3u8downloader.hls;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;

public class SegmentMergerTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void concatenatesSegmentsInOrder() throws Exception {
        File a = folder.newFile("0.ts");
        File b = folder.newFile("1.ts");
        write(a, new byte[]{1, 2, 3});
        write(b, new byte[]{4, 5});
        File out = new File(folder.getRoot(), "out.mp4");
        SegmentMerger.merge(Arrays.asList(a, b), out);
        assertArrayEquals(new byte[]{1, 2, 3, 4, 5}, read(out));
    }

    private static void write(File file, byte[] data) throws Exception {
        FileOutputStream out = new FileOutputStream(file);
        out.write(data);
        out.close();
    }

    private static byte[] read(File file) throws Exception {
        java.io.FileInputStream in = new java.io.FileInputStream(file);
        byte[] data = new byte[(int) file.length()];
        in.read(data);
        in.close();
        return data;
    }
}
