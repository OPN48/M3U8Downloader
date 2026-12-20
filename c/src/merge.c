#include "merge.h"

#include "util.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

int merge_concat(const char **paths, int count, const char *out_path) {
    if (!paths || count <= 0 || !out_path) {
        return -1;
    }
    FILE *out = fopen(out_path, "wb");
    if (!out) {
        return -1;
    }
    char buf[64 * 1024];
    for (int i = 0; i < count; i++) {
        FILE *in = fopen(paths[i], "rb");
        if (!in) {
            fclose(out);
            return -1;
        }
        size_t n;
        while ((n = fread(buf, 1, sizeof(buf), in)) > 0) {
            if (fwrite(buf, 1, n, out) != n) {
                fclose(in);
                fclose(out);
                return -1;
            }
        }
        fclose(in);
    }
    if (fflush(out) != 0) {
        fclose(out);
        return -1;
    }
    fclose(out);
    return 0;
}

int ffmpeg_available(void) {
    return system("ffmpeg -version >/dev/null 2>&1") == 0;
}

int ffmpeg_remux(const char *input, const char *output) {
    if (!input || !output) {
        return -1;
    }
    /* Quote paths simply; reject quotes to avoid injection. */
    if (strchr(input, '\'') || strchr(output, '\'')) {
        return -1;
    }
    char cmd[8192];
    int n = snprintf(cmd, sizeof(cmd),
                     "ffmpeg -y -loglevel error -i '%s' -c copy '%s' >/dev/null 2>&1",
                     input, output);
    if (n < 0 || (size_t)n >= sizeof(cmd)) {
        return -1;
    }
    return system(cmd) == 0 ? 0 : -1;
}
