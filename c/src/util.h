#ifndef M3U8_UTIL_H
#define M3U8_UTIL_H

#include <stddef.h>
#include <stdint.h>
#include <stdio.h>

char *xstrdup(const char *s);
char *xstrndup(const char *s, size_t n);
void *xmalloc(size_t n);
void *xrealloc(void *p, size_t n);

char *str_trim(char *s);
int str_starts_with(const char *s, const char *prefix);
int str_ends_with_ci(const char *s, const char *suffix);
int str_eq_ci(const char *a, const char *b);

char *read_file(const char *path, size_t *out_len);
int write_file(const char *path, const void *data, size_t len);
int file_exists(const char *path);
int64_t file_size(const char *path);
int mkdir_p(const char *path);
int path_join(char *out, size_t outsz, const char *a, const char *b);
void sanitize_filename(char *s);
char *uri_basename(const char *uri);

int hex_decode(const char *hex, unsigned char *out, size_t out_len);
void hex_encode(const unsigned char *in, size_t len, char *out);

#endif
