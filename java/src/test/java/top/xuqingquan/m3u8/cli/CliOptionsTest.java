package top.xuqingquan.m3u8.cli;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CliOptionsTest {
    @Test
    void helpFlagsDoNotRequireUrl() {
        assertTrue(CliOptions.parse(new String[] {"--help"}).isHelp());
        assertTrue(CliOptions.parse(new String[] {"-h"}).isHelp());
        assertTrue(CliOptions.parse(new String[0]).isHelp());
    }

    @Test
    void parseDownloadFlags() {
        CliOptions options = CliOptions.parse(new String[] {
                "-u", "https://example.com/a.m3u8",
                "-d", "out",
                "-n", "movie",
                "-w", "8",
                "-H", "Referer: https://example.com",
                "-H", "User-Agent: Test",
                "--timeout", "12",
                "--retries", "4"
        });
        assertFalse(options.isHelp());
        assertEquals("https://example.com/a.m3u8", options.getUrl());
        assertEquals("out", options.getDirectory());
        assertEquals("movie", options.getName());
        assertEquals(8, options.getThreads());
        assertEquals(12, options.getTimeoutSeconds());
        assertEquals(4, options.getRetries());
        assertEquals("https://example.com", options.headers().get("Referer"));
        assertEquals("Test", options.headers().get("User-Agent"));
    }

    @Test
    void defaults() {
        CliOptions options = CliOptions.parse(new String[] {"-u", "https://example.com/a.m3u8"});
        assertEquals(5, options.getThreads());
        assertEquals("downloads", options.getDirectory());
        assertEquals(30, options.getTimeoutSeconds());
        assertEquals(3, options.getRetries());
    }

    @Test
    void helpTextMentionsFlags() {
        String help = CliOptions.helpText();
        assertTrue(help.contains("-u"));
        assertTrue(help.contains("--timeout"));
        assertTrue(help.contains("--retries"));
        assertTrue(help.contains("-H"));
    }

    @Test
    void mainHelpExitsZeroWithoutNetwork() {
        assertEquals(0, Main.run(new String[] {"--help"}));
        assertEquals(0, Main.run(new String[] {"-h"}));
    }
}
