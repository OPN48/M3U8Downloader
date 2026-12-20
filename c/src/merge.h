#ifndef M3U8_MERGE_H
#define M3U8_MERGE_H

#include <stddef.h>

/* Concatenate files in order into out_path. */
int merge_concat(const char **paths, int count, const char *out_path);

/* Return 1 if ffmpeg is on PATH. */
int ffmpeg_available(void);

/* Remux input to MP4 with stream copy. Returns 0 on success. */
int ffmpeg_remux(const char *input, const char *output);

#endif
