package top.xuqingquan.m3u8.cli;

import top.xuqingquan.m3u8.download.HlsDownloader;

import java.nio.file.Path;

/**
 * CLI entry point. {@code --help} prints usage and exits without any network I/O.
 */
public final class Main {
    private Main() {
    }

    public static void main(String[] args) {
        int code = run(args);
        if (code != 0) {
            System.exit(code);
        }
    }

    static int run(String[] args) {
        CliOptions options;
        try {
            options = CliOptions.parse(args);
        } catch (IllegalArgumentException e) {
            System.err.println("error: " + e.getMessage());
            System.err.print(CliOptions.helpText());
            return 1;
        }
        if (options.isHelp()) {
            System.out.print(CliOptions.helpText());
            return 0;
        }
        try {
            Path output = new HlsDownloader(options).download();
            System.out.println("done: " + output.toAbsolutePath());
            return 0;
        } catch (Exception e) {
            System.err.println("error: " + e.getMessage());
            e.printStackTrace(System.err);
            return 2;
        }
    }
}
