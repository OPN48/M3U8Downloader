package top.xuqingquan.m3u8.cli;

import top.xuqingquan.m3u8.download.HttpFetcher;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Command-line flags for the Java HLS downloader.
 */
public final class CliOptions {
    public static final int DEFAULT_THREADS = 5;
    public static final int DEFAULT_TIMEOUT_SECONDS = 30;
    public static final int DEFAULT_RETRIES = 3;
    public static final String DEFAULT_DIR = "downloads";

    private String url;
    private String directory = DEFAULT_DIR;
    private String name;
    private int threads = DEFAULT_THREADS;
    private int timeoutSeconds = DEFAULT_TIMEOUT_SECONDS;
    private int retries = DEFAULT_RETRIES;
    private final List<String> rawHeaders = new ArrayList<String>();
    private boolean help;

    public static CliOptions parse(String[] args) {
        CliOptions options = new CliOptions();
        if (args == null || args.length == 0) {
            options.help = true;
            return options;
        }
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if ("-h".equals(arg) || "--help".equals(arg) || "-help".equals(arg)) {
                options.help = true;
                return options;
            }
            if ("-u".equals(arg) || "--url".equals(arg)) {
                options.url = requireValue(args, ++i, arg);
            } else if ("-d".equals(arg) || "--dir".equals(arg)) {
                options.directory = requireValue(args, ++i, arg);
            } else if ("-n".equals(arg) || "--name".equals(arg)) {
                options.name = requireValue(args, ++i, arg);
            } else if ("-w".equals(arg) || "--threads".equals(arg) || "--workers".equals(arg)) {
                options.threads = parsePositiveInt(requireValue(args, ++i, arg), arg);
            } else if ("-H".equals(arg) || "--header".equals(arg)) {
                options.rawHeaders.add(requireValue(args, ++i, arg));
            } else if ("--timeout".equals(arg)) {
                options.timeoutSeconds = parsePositiveInt(requireValue(args, ++i, arg), arg);
            } else if ("--retries".equals(arg)) {
                options.retries = parseNonNegativeInt(requireValue(args, ++i, arg), arg);
            } else if (arg.startsWith("-")) {
                throw new IllegalArgumentException("unknown option: " + arg);
            } else if (options.url == null && looksLikeUrl(arg)) {
                options.url = arg;
            } else {
                throw new IllegalArgumentException("unexpected argument: " + arg);
            }
        }
        if (options.url == null || options.url.trim().isEmpty()) {
            options.help = true;
        }
        return options;
    }

    public static String helpText() {
        String nl = System.lineSeparator();
        StringBuilder sb = new StringBuilder();
        sb.append("M3U8Downloader Java CLI — download HLS/M3U8 playlists").append(nl);
        sb.append(nl);
        sb.append("Usage:").append(nl);
        sb.append("  mvn -q -f java/pom.xml exec:java -Dexec.args=\"-u <url> [options]\"").append(nl);
        sb.append("  java -jar java/target/m3u8-downloader-1.0.0.jar -u <url> [options]").append(nl);
        sb.append(nl);
        sb.append("Options:").append(nl);
        sb.append("  -u, --url <url>         Playlist URL (required)").append(nl);
        sb.append("  -d, --dir <dir>         Output directory (default: downloads)").append(nl);
        sb.append("  -n, --name <name>       Output file name without extension (default: from URL)").append(nl);
        sb.append("  -w, --threads <n>       Concurrent segment downloads (default: 5)").append(nl);
        sb.append("  -H, --header <h>        Extra HTTP header, repeatable, e.g. -H \"Referer: https://example.com\"").append(nl);
        sb.append("      --timeout <sec>     HTTP timeout in seconds (default: 30)").append(nl);
        sb.append("      --retries <n>       Retry count after the first attempt (default: 3)").append(nl);
        sb.append("  -h, --help              Show this help and exit").append(nl);
        sb.append(nl);
        sb.append("Notes:").append(nl);
        sb.append("  Master playlists pick the highest BANDWIDTH variant.").append(nl);
        sb.append("  AES-128-CBC segments are decrypted; SAMPLE-AES is rejected.").append(nl);
        sb.append("  If ffmpeg is on PATH, the merged file is remuxed to MP4.").append(nl);
        return sb.toString();
    }

    public boolean isHelp() {
        return help;
    }

    public String getUrl() {
        return url;
    }

    public String getDirectory() {
        return directory;
    }

    public String getName() {
        return name;
    }

    public int getThreads() {
        return threads;
    }

    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public Duration timeout() {
        return Duration.ofSeconds(timeoutSeconds);
    }

    public int getRetries() {
        return retries;
    }

    public List<String> getRawHeaders() {
        return rawHeaders;
    }

    public Map<String, String> headers() {
        return HttpFetcher.parseHeaderList(rawHeaders);
    }

    private static String requireValue(String[] args, int index, String option) {
        if (index >= args.length) {
            throw new IllegalArgumentException("missing value for " + option);
        }
        return args[index];
    }

    private static int parsePositiveInt(String raw, String option) {
        try {
            int value = Integer.parseInt(raw);
            if (value <= 0) {
                throw new IllegalArgumentException(option + " must be > 0");
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(option + " must be an integer: " + raw);
        }
    }

    private static int parseNonNegativeInt(String raw, String option) {
        try {
            int value = Integer.parseInt(raw);
            if (value < 0) {
                throw new IllegalArgumentException(option + " must be >= 0");
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(option + " must be an integer: " + raw);
        }
    }

    private static boolean looksLikeUrl(String arg) {
        String lower = arg.toLowerCase();
        return lower.startsWith("http://") || lower.startsWith("https://");
    }
}
