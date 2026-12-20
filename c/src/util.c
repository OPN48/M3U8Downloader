#include "util.h"

#include <ctype.h>
#include <errno.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

void *xmalloc(size_t n) {
    void *p = malloc(n ? n : 1);
    if (!p) {
        fprintf(stderr, "out of memory\n");
        exit(1);
    }
    return p;
}

void *xrealloc(void *p, size_t n) {
    void *q = realloc(p, n ? n : 1);
    if (!q) {
        fprintf(stderr, "out of memory\n");
        exit(1);
    }
    return q;
}

char *xstrdup(const char *s) {
    if (!s) {
        s = "";
    }
    size_t n = strlen(s);
    char *d = xmalloc(n + 1);
    memcpy(d, s, n + 1);
    return d;
}

char *xstrndup(const char *s, size_t n) {
    char *d = xmalloc(n + 1);
    memcpy(d, s, n);
    d[n] = '\0';
    return d;
}

char *str_trim(char *s) {
    if (!s) {
        return s;
    }
    while (*s && isspace((unsigned char)*s)) {
        s++;
    }
    if (*s == '\0') {
        return s;
    }
    char *end = s + strlen(s) - 1;
    while (end > s && isspace((unsigned char)*end)) {
        *end-- = '\0';
    }
    return s;
}

int str_starts_with(const char *s, const char *prefix) {
    return strncmp(s, prefix, strlen(prefix)) == 0;
}

int str_eq_ci(const char *a, const char *b) {
    while (*a && *b) {
        if (tolower((unsigned char)*a) != tolower((unsigned char)*b)) {
            return 0;
        }
        a++;
        b++;
    }
    return *a == '\0' && *b == '\0';
}

int str_ends_with_ci(const char *s, const char *suffix) {
    size_t n = strlen(s);
    size_t m = strlen(suffix);
    if (m > n) {
        return 0;
    }
    return str_eq_ci(s + n - m, suffix);
}

char *read_file(const char *path, size_t *out_len) {
    FILE *fp = fopen(path, "rb");
    if (!fp) {
        return NULL;
    }
    if (fseek(fp, 0, SEEK_END) != 0) {
        fclose(fp);
        return NULL;
    }
    long sz = ftell(fp);
    if (sz < 0) {
        fclose(fp);
        return NULL;
    }
    rewind(fp);
    char *buf = xmalloc((size_t)sz + 1);
    size_t n = fread(buf, 1, (size_t)sz, fp);
    fclose(fp);
    buf[n] = '\0';
    if (out_len) {
        *out_len = n;
    }
    return buf;
}

int write_file(const char *path, const void *data, size_t len) {
    FILE *fp = fopen(path, "wb");
    if (!fp) {
        return -1;
    }
    size_t n = fwrite(data, 1, len, fp);
    int rc = (n == len && fflush(fp) == 0) ? 0 : -1;
    fclose(fp);
    return rc;
}

int file_exists(const char *path) {
    struct stat st;
    return stat(path, &st) == 0 && S_ISREG(st.st_mode);
}

int64_t file_size(const char *path) {
    struct stat st;
    if (stat(path, &st) != 0) {
        return -1;
    }
    return (int64_t)st.st_size;
}

int mkdir_p(const char *path) {
    if (!path || !*path) {
        return -1;
    }
    char *tmp = xstrdup(path);
    size_t n = strlen(tmp);
    if (n > 1 && tmp[n - 1] == '/') {
        tmp[n - 1] = '\0';
    }
    for (char *p = tmp + 1; *p; p++) {
        if (*p == '/') {
            *p = '\0';
            if (mkdir(tmp, 0755) != 0 && errno != EEXIST) {
                free(tmp);
                return -1;
            }
            *p = '/';
        }
    }
    int rc = 0;
    if (mkdir(tmp, 0755) != 0 && errno != EEXIST) {
        rc = -1;
    }
    free(tmp);
    return rc;
}

int path_join(char *out, size_t outsz, const char *a, const char *b) {
    if (!a || !*a) {
        return snprintf(out, outsz, "%s", b ? b : "") < (int)outsz ? 0 : -1;
    }
    if (!b || !*b) {
        return snprintf(out, outsz, "%s", a) < (int)outsz ? 0 : -1;
    }
    if (a[strlen(a) - 1] == '/') {
        return snprintf(out, outsz, "%s%s", a, b) < (int)outsz ? 0 : -1;
    }
    return snprintf(out, outsz, "%s/%s", a, b) < (int)outsz ? 0 : -1;
}

void sanitize_filename(char *s) {
    for (; *s; s++) {
        unsigned char c = (unsigned char)*s;
        if (c < 32 || strchr("/\\:*?\"<>|", *s)) {
            *s = '_';
        }
    }
}

char *uri_basename(const char *uri) {
    if (!uri) {
        return xstrdup("segment");
    }
    const char *q = strchr(uri, '?');
    size_t n = q ? (size_t)(q - uri) : strlen(uri);
    const char *slash = uri;
    for (size_t i = 0; i < n; i++) {
        if (uri[i] == '/') {
            slash = uri + i + 1;
        }
    }
    size_t bn = (size_t)((uri + n) - slash);
    if (bn == 0) {
        return xstrdup("segment");
    }
    char *base = xstrndup(slash, bn);
    sanitize_filename(base);
    if (base[0] == '\0') {
        free(base);
        return xstrdup("segment");
    }
    return base;
}

int hex_decode(const char *hex, unsigned char *out, size_t out_len) {
    if (!hex) {
        return -1;
    }
    if (hex[0] == '0' && (hex[1] == 'x' || hex[1] == 'X')) {
        hex += 2;
    }
    size_t hex_len = strlen(hex);
    if (hex_len == 0 || hex_len > out_len * 2) {
        return -1;
    }
    memset(out, 0, out_len);
    size_t pad = out_len * 2 - hex_len;
    for (size_t i = 0; i < hex_len; i++) {
        char c = hex[i];
        int v;
        if (c >= '0' && c <= '9') {
            v = c - '0';
        } else if (c >= 'a' && c <= 'f') {
            v = c - 'a' + 10;
        } else if (c >= 'A' && c <= 'F') {
            v = c - 'A' + 10;
        } else {
            return -1;
        }
        size_t pos = pad + i;
        if (pos % 2 == 0) {
            out[pos / 2] |= (unsigned char)(v << 4);
        } else {
            out[pos / 2] |= (unsigned char)v;
        }
    }
    return 0;
}

void hex_encode(const unsigned char *in, size_t len, char *out) {
    static const char *digits = "0123456789abcdef";
    for (size_t i = 0; i < len; i++) {
        out[i * 2] = digits[in[i] >> 4];
        out[i * 2 + 1] = digits[in[i] & 0xf];
    }
    out[len * 2] = '\0';
}
