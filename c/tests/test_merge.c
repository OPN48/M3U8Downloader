#include "test_common.h"

#include "merge.h"
#include "util.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

int main(void) {
    char tmpl[] = "/tmp/m3u8mergeXXXXXX";
    char *dir = mkdtemp(tmpl);
    CHECK(dir != NULL);
    if (!dir) {
        return 1;
    }

    char p0[256], p1[256], p2[256], initp[256], outp[256];
    snprintf(initp, sizeof(initp), "%s/init.mp4", dir);
    snprintf(p0, sizeof(p0), "%s/00000_seg0.ts", dir);
    snprintf(p1, sizeof(p1), "%s/00001_seg1.ts", dir);
    snprintf(p2, sizeof(p2), "%s/00002_seg2.ts", dir);
    snprintf(outp, sizeof(outp), "%s/out.bin", dir);

    CHECK(write_file(p0, "AAA", 3) == 0);
    CHECK(write_file(p1, "BB", 2) == 0);
    CHECK(write_file(p2, "C", 1) == 0);

    const char *ts_paths[] = {p0, p1, p2};
    CHECK(merge_concat(ts_paths, 3, outp) == 0);
    size_t n = 0;
    char *got = read_file(outp, &n);
    CHECK(got != NULL);
    CHECK_EQ_INT(n, 6);
    CHECK(got && memcmp(got, "AAABBC", 6) == 0);
    free(got);

    CHECK(write_file(initp, "INIT", 4) == 0);
    const char *fmp4_paths[] = {initp, p0, p1, p2};
    CHECK(merge_concat(fmp4_paths, 4, outp) == 0);
    got = read_file(outp, &n);
    CHECK_EQ_INT(n, 10);
    CHECK(got && memcmp(got, "INITAAABBC", 10) == 0);
    free(got);

    /* Missing file fails. */
    const char *bad[] = {p0, "/tmp/m3u8-missing-segment-xyz"};
    CHECK(merge_concat(bad, 2, outp) != 0);

    unlink(p0);
    unlink(p1);
    unlink(p2);
    unlink(initp);
    unlink(outp);
    rmdir(dir);

    if (g_fails) {
        fprintf(stderr, "%d/%d checks failed\n", g_fails, g_checks);
        return 1;
    }
    printf("merge: %d checks passed\n", g_checks);
    return 0;
}
