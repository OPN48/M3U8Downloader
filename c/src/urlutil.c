#define _POSIX_C_SOURCE 200809L

#include "urlutil.h"

#include "util.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef struct {
    char scheme[16];
    char host[512];
    char path[2048];
    char query[2048];
} UrlParts;

static int parse_url(const char *url, UrlParts *p) {
    memset(p, 0, sizeof(*p));
    const char *s = url;
    const char *scheme_end = strstr(s, "://");
    if (!scheme_end) {
        return -1;
    }
    size_t sl = (size_t)(scheme_end - s);
    if (sl == 0 || sl >= sizeof(p->scheme)) {
        return -1;
    }
    memcpy(p->scheme, s, sl);
    p->scheme[sl] = '\0';
    s = scheme_end + 3;

    const char *path = strchr(s, '/');
    const char *query = strchr(s, '?');
    const char *host_end;
    if (path && query) {
        host_end = path < query ? path : query;
    } else if (path) {
        host_end = path;
    } else if (query) {
        host_end = query;
    } else {
        host_end = s + strlen(s);
    }
    size_t hl = (size_t)(host_end - s);
    if (hl == 0 || hl >= sizeof(p->host)) {
        return -1;
    }
    memcpy(p->host, s, hl);
    p->host[hl] = '\0';

    if (path && (!query || path < query)) {
        const char *path_end = query ? query : path + strlen(path);
        size_t pl = (size_t)(path_end - path);
        if (pl >= sizeof(p->path)) {
            return -1;
        }
        memcpy(p->path, path, pl);
        p->path[pl] = '\0';
    } else {
        strcpy(p->path, "/");
    }
    if (query) {
        if (strlen(query + 1) >= sizeof(p->query)) {
            return -1;
        }
        strcpy(p->query, query + 1);
    }
    return 0;
}

static void normalize_path(char *path) {
    char tmp[2048];
    char *stack[256];
    int sp = 0;
    size_t n = strlen(path);
    if (n >= sizeof(tmp)) {
        n = sizeof(tmp) - 1;
    }
    memcpy(tmp, path, n);
    tmp[n] = '\0';

    int absolute = tmp[0] == '/';
    char *save = NULL;
    char *tok = strtok_r(tmp, "/", &save);
    while (tok) {
        if (strcmp(tok, ".") == 0 || tok[0] == '\0') {
            /* skip */
        } else if (strcmp(tok, "..") == 0) {
            if (sp > 0) {
                sp--;
            }
        } else if (sp < 256) {
            stack[sp++] = tok;
        }
        tok = strtok_r(NULL, "/", &save);
    }

    char out[2048];
    size_t used = 0;
    if (absolute) {
        out[used++] = '/';
    }
    for (int i = 0; i < sp; i++) {
        size_t l = strlen(stack[i]);
        if (used + l + 2 >= sizeof(out)) {
            break;
        }
        if (i > 0 || !absolute) {
            if (used > 0 && out[used - 1] != '/') {
                out[used++] = '/';
            }
        }
        memcpy(out + used, stack[i], l);
        used += l;
    }
    if (used == 0) {
        out[used++] = absolute ? '/' : '.';
    }
    /* keep trailing slash if original had one and we still have a path */
    if (n > 1 && path[strlen(path) - 1] == '/' && out[used - 1] != '/') {
        if (used + 1 < sizeof(out)) {
            out[used++] = '/';
        }
    }
    out[used] = '\0';
    strcpy(path, out);
}

static void dirname_path(char *path) {
    char *slash = strrchr(path, '/');
    if (!slash) {
        strcpy(path, "/");
        return;
    }
    slash[1] = '\0';
}

int url_resolve(const char *base, const char *ref, char *out, size_t outsz) {
    if (!ref || !*ref || !out || outsz == 0) {
        return -1;
    }

    if (str_starts_with(ref, "http://") || str_starts_with(ref, "https://") ||
        str_starts_with(ref, "HTTP://") || str_starts_with(ref, "HTTPS://")) {
        if (strlen(ref) >= outsz) {
            return -1;
        }
        strcpy(out, ref);
        return 0;
    }

    if (!base || !*base) {
        if (strlen(ref) >= outsz) {
            return -1;
        }
        strcpy(out, ref);
        return 0;
    }

    UrlParts b;
    if (parse_url(base, &b) != 0) {
        return -1;
    }

    if (ref[0] == '/' && ref[1] == '/') {
        int n = snprintf(out, outsz, "%s:%s", b.scheme, ref);
        return (n > 0 && (size_t)n < outsz) ? 0 : -1;
    }

    char path[2048];
    char query[2048];
    query[0] = '\0';

    const char *q = strchr(ref, '?');
    char refpath[2048];
    if (q) {
        size_t pl = (size_t)(q - ref);
        if (pl >= sizeof(refpath) || strlen(q + 1) >= sizeof(query)) {
            return -1;
        }
        memcpy(refpath, ref, pl);
        refpath[pl] = '\0';
        strcpy(query, q + 1);
    } else {
        if (strlen(ref) >= sizeof(refpath)) {
            return -1;
        }
        strcpy(refpath, ref);
    }

    if (refpath[0] == '/') {
        strcpy(path, refpath);
    } else if (refpath[0] == '\0') {
        strcpy(path, b.path);
        if (!q && b.query[0]) {
            strcpy(query, b.query);
        }
    } else {
        strcpy(path, b.path);
        dirname_path(path);
        size_t used = strlen(path);
        if (used + strlen(refpath) + 1 >= sizeof(path)) {
            return -1;
        }
        strcat(path, refpath);
    }

    normalize_path(path);

    int n;
    if (query[0]) {
        n = snprintf(out, outsz, "%s://%s%s?%s", b.scheme, b.host, path, query);
    } else {
        n = snprintf(out, outsz, "%s://%s%s", b.scheme, b.host, path);
    }
    return (n > 0 && (size_t)n < outsz) ? 0 : -1;
}
