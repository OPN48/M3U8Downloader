#include "http.h"

#include "util.h"

#include <curl/curl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

typedef struct {
    unsigned char *data;
    size_t len;
    size_t cap;
} MemBuf;

void http_global_init(void) {
    curl_global_init(CURL_GLOBAL_DEFAULT);
}

void http_global_cleanup(void) {
    curl_global_cleanup();
}

void http_response_free(HttpResponse *r) {
    if (!r) {
        return;
    }
    free(r->data);
    r->data = NULL;
    r->len = 0;
    r->status = 0;
}

static size_t write_mem(char *ptr, size_t size, size_t nmemb, void *userdata) {
    MemBuf *b = userdata;
    size_t n = size * nmemb;
    if (b->len + n + 1 > b->cap) {
        size_t cap = b->cap ? b->cap : 4096;
        while (cap < b->len + n + 1) {
            cap *= 2;
        }
        b->data = xrealloc(b->data, cap);
        b->cap = cap;
    }
    memcpy(b->data + b->len, ptr, n);
    b->len += n;
    b->data[b->len] = '\0';
    return n;
}

static size_t write_file_cb(char *ptr, size_t size, size_t nmemb, void *userdata) {
    return fwrite(ptr, size, nmemb, (FILE *)userdata);
}

static struct curl_slist *build_headers(const HttpConfig *cfg, int64_t range_off, int64_t range_len) {
    struct curl_slist *list = NULL;
    list = curl_slist_append(list, "User-Agent: m3u8download/1.0");
    if (cfg) {
        for (int i = 0; i < cfg->header_count; i++) {
            list = curl_slist_append(list, cfg->headers[i]);
        }
    }
    if (range_len >= 0) {
        char range[128];
        snprintf(range, sizeof(range), "Range: bytes=%lld-%lld",
                 (long long)range_off, (long long)(range_off + range_len - 1));
        list = curl_slist_append(list, range);
    }
    return list;
}

static int curl_setup(CURL *curl, const HttpConfig *cfg, const char *url, struct curl_slist *headers) {
    long timeout = (cfg && cfg->timeout_sec > 0) ? cfg->timeout_sec : 30;
    curl_easy_setopt(curl, CURLOPT_URL, url);
    curl_easy_setopt(curl, CURLOPT_HTTPGET, 1L);
    curl_easy_setopt(curl, CURLOPT_FOLLOWLOCATION, 1L);
    curl_easy_setopt(curl, CURLOPT_MAXREDIRS, 10L);
    curl_easy_setopt(curl, CURLOPT_TIMEOUT, timeout);
    curl_easy_setopt(curl, CURLOPT_CONNECTTIMEOUT, timeout);
    curl_easy_setopt(curl, CURLOPT_HTTPHEADER, headers);
    curl_easy_setopt(curl, CURLOPT_NOSIGNAL, 1L);
    curl_easy_setopt(curl, CURLOPT_ACCEPT_ENCODING, "");
    return 0;
}

static int should_retry_status(long status) {
    return status == 408 || status == 429 || status >= 500;
}

int http_get_mem(const HttpConfig *cfg, const char *url,
                 int64_t range_off, int64_t range_len,
                 HttpResponse *out, char *err, size_t errlen) {
    memset(out, 0, sizeof(*out));
    int retries = (cfg && cfg->retries >= 0) ? cfg->retries : 5;
    char last[256] = "request failed";

    for (int attempt = 0; attempt <= retries; attempt++) {
        CURL *curl = curl_easy_init();
        if (!curl) {
            snprintf(err, errlen, "curl_easy_init failed");
            return -1;
        }
        MemBuf buf = {0};
        struct curl_slist *headers = build_headers(cfg, range_off, range_len);
        curl_setup(curl, cfg, url, headers);
        curl_easy_setopt(curl, CURLOPT_WRITEFUNCTION, write_mem);
        curl_easy_setopt(curl, CURLOPT_WRITEDATA, &buf);

        CURLcode rc = curl_easy_perform(curl);
        long status = 0;
        curl_easy_getinfo(curl, CURLINFO_RESPONSE_CODE, &status);
        curl_slist_free_all(headers);
        curl_easy_cleanup(curl);

        if (rc == CURLE_OK && (status == 200 || status == 206)) {
            if (range_len >= 0 && status == 200 && (int64_t)buf.len > range_len) {
                /* Server ignored Range; slice locally if the body is large enough. */
                if (range_off + range_len <= (int64_t)buf.len) {
                    memmove(buf.data, buf.data + range_off, (size_t)range_len);
                    buf.len = (size_t)range_len;
                    buf.data[buf.len] = '\0';
                }
            }
            out->data = buf.data;
            out->len = buf.len;
            out->status = status;
            return 0;
        }

        free(buf.data);
        if (rc != CURLE_OK) {
            snprintf(last, sizeof(last), "%s", curl_easy_strerror(rc));
        } else {
            snprintf(last, sizeof(last), "HTTP %ld", status);
            if (!should_retry_status(status) && status != 0) {
                break;
            }
        }
        if (attempt < retries) {
            sleep(1);
        }
    }
    snprintf(err, errlen, "GET %s failed: %s", url, last);
    return -1;
}

int http_get_file(const HttpConfig *cfg, const char *url,
                  int64_t range_off, int64_t range_len,
                  const char *path, char *err, size_t errlen) {
    HttpResponse resp;
    if (http_get_mem(cfg, url, range_off, range_len, &resp, err, errlen) != 0) {
        return -1;
    }
    char part[4096];
    if (snprintf(part, sizeof(part), "%s.part", path) >= (int)sizeof(part)) {
        http_response_free(&resp);
        snprintf(err, errlen, "path too long");
        return -1;
    }
    if (write_file(part, resp.data ? resp.data : (unsigned char *)"", resp.len) != 0) {
        http_response_free(&resp);
        snprintf(err, errlen, "cannot write %s", part);
        return -1;
    }
    http_response_free(&resp);
    if (rename(part, path) != 0) {
        unlink(part);
        snprintf(err, errlen, "cannot rename %s", path);
        return -1;
    }
    return 0;
}
