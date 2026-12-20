#ifndef M3U8_PARSER_H
#define M3U8_PARSER_H

#include <stddef.h>
#include <stdint.h>

typedef enum {
    KEY_NONE = 0,
    KEY_AES128 = 1,
    KEY_SAMPLE_AES = 2
} KeyMethod;

typedef struct {
    char *uri;
    int64_t bandwidth;
} Variant;

typedef struct {
    char *uri;
    char *url;
    double duration;
    uint64_t media_sequence;
    int has_byterange;
    int64_t byterange_length;
    int64_t byterange_offset;
    KeyMethod method;
    char *key_uri;
    char *key_url;
    unsigned char iv[16];
    int has_explicit_iv;
    char *map_uri;
    char *map_url;
    int map_has_byterange;
    int64_t map_byterange_length;
    int64_t map_byterange_offset;
} Segment;

typedef struct {
    int is_master;
    int has_endlist;
    uint64_t media_sequence;
    int variant_count;
    Variant *variants;
    int chosen_variant;
    int segment_count;
    Segment *segments;
    int has_map;
} Playlist;

void playlist_init(Playlist *p);
void playlist_free(Playlist *p);

/* Parse playlist text. base_url may be NULL (URLs left unresolved).
 * SAMPLE-AES causes a parse error. Returns 0 on success. */
int playlist_parse(const char *text, const char *base_url, Playlist *out,
                   char *err, size_t errlen);

int playlist_select_best(const Playlist *p);

void iv_from_media_sequence(uint64_t seq, unsigned char iv[16]);

#endif
