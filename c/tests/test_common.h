#ifndef TEST_COMMON_H
#define TEST_COMMON_H

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int g_fails = 0;
static int g_checks = 0;

#define CHECK(cond) do { \
    g_checks++; \
    if (!(cond)) { \
        fprintf(stderr, "FAIL %s:%d: %s\n", __FILE__, __LINE__, #cond); \
        g_fails++; \
    } \
} while (0)

#define CHECK_EQ_INT(a, b) do { \
    long long _a = (long long)(a); \
    long long _b = (long long)(b); \
    g_checks++; \
    if (_a != _b) { \
        fprintf(stderr, "FAIL %s:%d: %s (%lld) != %s (%lld)\n", \
                __FILE__, __LINE__, #a, _a, #b, _b); \
        g_fails++; \
    } \
} while (0)

#define CHECK_EQ_STR(a, b) do { \
    const char *_a = (a); \
    const char *_b = (b); \
    g_checks++; \
    if (!_a || !_b || strcmp(_a, _b) != 0) { \
        fprintf(stderr, "FAIL %s:%d: \"%s\" != \"%s\"\n", \
                __FILE__, __LINE__, _a ? _a : "(null)", _b ? _b : "(null)"); \
        g_fails++; \
    } \
} while (0)

static char *read_all(const char *path) {
    FILE *fp = fopen(path, "rb");
    if (!fp) {
        return NULL;
    }
    fseek(fp, 0, SEEK_END);
    long n = ftell(fp);
    rewind(fp);
    char *buf = malloc((size_t)n + 1);
    if (!buf) {
        fclose(fp);
        return NULL;
    }
    size_t r = fread(buf, 1, (size_t)n, fp);
    fclose(fp);
    buf[r] = '\0';
    return buf;
}

static int testdata_path(char *out, size_t outsz, const char *name) {
#ifdef TESTDATA_DIR
    return snprintf(out, outsz, "%s/%s", TESTDATA_DIR, name) < (int)outsz ? 0 : -1;
#else
    return snprintf(out, outsz, "../testdata/%s", name) < (int)outsz ? 0 : -1;
#endif
}

#endif
