#ifndef M3U8_DOWNLOAD_H
#define M3U8_DOWNLOAD_H

#include "http.h"
#include "parser.h"

typedef struct {
    const char *out_dir;
    const char *seg_dir;
    int threads;
    HttpConfig http;
} DownloadConfig;

/* Download MAP init sections and media segments. Decrypts AES-128 in place.
 * Fills paths_out with malloc'd file paths in merge order (caller frees). */
int download_playlist(const Playlist *pl, const DownloadConfig *cfg,
                      char ***paths_out, int *path_count,
                      char *err, size_t errlen);

#endif
