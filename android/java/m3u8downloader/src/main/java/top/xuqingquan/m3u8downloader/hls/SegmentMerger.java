package top.xuqingquan.m3u8downloader.hls;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.List;

/**
 * Concatenate downloaded TS or fMP4 segments into one output file.
 */
public final class SegmentMerger {

    private SegmentMerger() {
    }

    public static void merge(List<File> parts, File output) throws HlsException {
        if (parts == null || parts.isEmpty()) {
            throw new HlsException("No segments to merge");
        }
        File parent = output.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new HlsException("Unable to create directory " + parent);
        }
        File tmp = new File(output.getAbsolutePath() + ".merging");
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(tmp);
            byte[] buffer = new byte[16 * 1024];
            for (int i = 0; i < parts.size(); i++) {
                File part = parts.get(i);
                if (part == null || !part.exists() || part.length() <= 0) {
                    throw new HlsException("Missing segment file: " + part);
                }
                FileInputStream in = null;
                try {
                    in = new FileInputStream(part);
                    int read;
                    while ((read = in.read(buffer)) >= 0) {
                        out.write(buffer, 0, read);
                    }
                } finally {
                    if (in != null) {
                        try {
                            in.close();
                        } catch (IOException ignored) {
                        }
                    }
                }
            }
            out.flush();
        } catch (IOException e) {
            throw new HlsException("Failed to merge segments into " + output, e);
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {
                }
            }
        }
        if (output.exists() && !output.delete()) {
            throw new HlsException("Unable to replace existing output " + output);
        }
        if (!tmp.renameTo(output)) {
            throw new HlsException("Unable to rename merged file to " + output);
        }
    }
}
