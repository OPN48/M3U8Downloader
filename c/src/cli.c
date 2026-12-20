#include "cli.h"

#include "util.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

void cli_print_help(const char *argv0) {
    const char *prog = argv0 && argv0[0] ? argv0 : "m3u8download";
    printf("Usage: %s -u URL [options]\n", prog);
    printf("Download an HLS/M3U8 VOD playlist (RFC 8216) and merge segments.\n\n");
    printf("  -u URL          playlist URL\n");
    printf("  -d DIR          output directory (default: downloads)\n");
    printf("  -n NAME         output basename without extension (default: new)\n");
    printf("  -w N            download threads (default: 5)\n");
    printf("  -H HEADER       extra HTTP header, repeatable (e.g. 'Referer: https://example.com')\n");
    printf("  --timeout SEC   HTTP timeout in seconds (default: 30)\n");
    printf("  --retries N     retries per request after the first attempt (default: 5)\n");
    printf("  -h              show this help\n");
}

static int need_arg(int i, int argc, char *err, size_t errlen, const char *flag) {
    if (i + 1 >= argc) {
        snprintf(err, errlen, "missing value for %s", flag);
        return -1;
    }
    return 0;
}

int cli_parse(int argc, char **argv, CliOptions *opt, char *err, size_t errlen) {
    memset(opt, 0, sizeof(*opt));
    opt->out_dir = "downloads";
    opt->name = "new";
    opt->threads = 5;
    opt->timeout_sec = 30;
    opt->retries = 5;

    for (int i = 1; i < argc; i++) {
        const char *a = argv[i];
        if (strcmp(a, "-h") == 0 || strcmp(a, "--help") == 0) {
            opt->help = 1;
            return 0;
        }
        if (strcmp(a, "-u") == 0) {
            if (need_arg(i, argc, err, errlen, "-u") != 0) {
                return -1;
            }
            opt->url = argv[++i];
            continue;
        }
        if (strcmp(a, "-d") == 0) {
            if (need_arg(i, argc, err, errlen, "-d") != 0) {
                return -1;
            }
            opt->out_dir = argv[++i];
            continue;
        }
        if (strcmp(a, "-n") == 0) {
            if (need_arg(i, argc, err, errlen, "-n") != 0) {
                return -1;
            }
            opt->name = argv[++i];
            continue;
        }
        if (strcmp(a, "-w") == 0) {
            if (need_arg(i, argc, err, errlen, "-w") != 0) {
                return -1;
            }
            opt->threads = atoi(argv[++i]);
            if (opt->threads <= 0) {
                snprintf(err, errlen, "threads must be >= 1");
                return -1;
            }
            continue;
        }
        if (strcmp(a, "-H") == 0) {
            if (need_arg(i, argc, err, errlen, "-H") != 0) {
                return -1;
            }
            opt->headers = xrealloc(opt->headers, sizeof(char *) * (size_t)(opt->header_count + 1));
            opt->headers[opt->header_count++] = argv[++i];
            continue;
        }
        if (strcmp(a, "--timeout") == 0 || strncmp(a, "--timeout=", 10) == 0) {
            const char *v;
            if (strncmp(a, "--timeout=", 10) == 0) {
                v = a + 10;
            } else {
                if (need_arg(i, argc, err, errlen, "--timeout") != 0) {
                    return -1;
                }
                v = argv[++i];
            }
            opt->timeout_sec = strtol(v, NULL, 10);
            if (opt->timeout_sec <= 0) {
                snprintf(err, errlen, "timeout must be >= 1");
                return -1;
            }
            continue;
        }
        if (strcmp(a, "--retries") == 0 || strncmp(a, "--retries=", 10) == 0) {
            const char *v;
            if (strncmp(a, "--retries=", 10) == 0) {
                v = a + 10;
            } else {
                if (need_arg(i, argc, err, errlen, "--retries") != 0) {
                    return -1;
                }
                v = argv[++i];
            }
            opt->retries = atoi(v);
            if (opt->retries < 0) {
                snprintf(err, errlen, "retries must be >= 0");
                return -1;
            }
            continue;
        }
        if (a[0] != '-' && !opt->url) {
            opt->url = a;
            continue;
        }
        snprintf(err, errlen, "unknown argument: %s", a);
        return -1;
    }
    return 0;
}

void cli_free(CliOptions *opt) {
    free(opt->headers);
    opt->headers = NULL;
    opt->header_count = 0;
}
