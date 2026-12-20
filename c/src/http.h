#ifndef M3U8_HTTP_H
#define M3U8_HTTP_H

#include <stddef.h>
#include <stdint.h>

typedef struct {
    char **headers;
    int header_count;
    long timeout_sec;
    int retries;
} HttpConfig;

typedef struct {
    unsigned char *data;
    size_t len;
    long status;
} HttpResponse;

void http_global_init(void);
void http_global_cleanup(void);

void http_response_free(HttpResponse *r);

/* GET into memory. range_len < 0 means no Range header. */
int http_get_mem(const HttpConfig *cfg, const char *url,
                 int64_t range_off, int64_t range_len,
                 HttpResponse *out, char *err, size_t errlen);

/* GET into a file path (writes to path.part then rename). */
int http_get_file(const HttpConfig *cfg, const char *url,
                  int64_t range_off, int64_t range_len,
                  const char *path, char *err, size_t errlen);

#endif
