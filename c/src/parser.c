#include "parser.h"

#include "urlutil.h"
#include "util.h"

#include <ctype.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

void iv_from_media_sequence(uint64_t seq, unsigned char iv[16]) {
    memset(iv, 0, 16);
    for (int i = 0; i < 8; i++) {
        iv[15 - i] = (unsigned char)((seq >> (8 * i)) & 0xff);
    }
}

void playlist_init(Playlist *p) {
    memset(p, 0, sizeof(*p));
    p->chosen_variant = -1;
}

static void segment_free(Segment *s) {
    free(s->uri);
    free(s->url);
    free(s->key_uri);
    free(s->key_url);
    free(s->map_uri);
    free(s->map_url);
}

void playlist_free(Playlist *p) {
    if (!p) {
        return;
    }
    for (int i = 0; i < p->variant_count; i++) {
        free(p->variants[i].uri);
    }
    free(p->variants);
    for (int i = 0; i < p->segment_count; i++) {
        segment_free(&p->segments[i]);
    }
    free(p->segments);
    playlist_init(p);
}

int playlist_select_best(const Playlist *p) {
    if (!p || p->variant_count <= 0) {
        return -1;
    }
    int best = 0;
    for (int i = 1; i < p->variant_count; i++) {
        if (p->variants[i].bandwidth > p->variants[best].bandwidth) {
            best = i;
        }
    }
    return best;
}

static int set_err(char *err, size_t errlen, const char *msg) {
    if (err && errlen) {
        snprintf(err, errlen, "%s", msg);
    }
    return -1;
}

static char *resolve_or_copy(const char *base, const char *uri) {
    if (!uri) {
        return NULL;
    }
    if (!base || !*base) {
        return xstrdup(uri);
    }
    char buf[4096];
    if (url_resolve(base, uri, buf, sizeof(buf)) != 0) {
        return xstrdup(uri);
    }
    return xstrdup(buf);
}

/* Find ATTR= in a tag attribute list, honoring quoted values. */
static const char *find_attr(const char *attrs, const char *name) {
    size_t nlen = strlen(name);
    const char *p = attrs;
    while (*p) {
        while (*p == ' ' || *p == ',') {
            p++;
        }
        if (!*p) {
            break;
        }
        const char *eq = p;
        while (*eq && *eq != '=' && *eq != ',') {
            eq++;
        }
        if (*eq != '=') {
            p = eq;
            continue;
        }
        size_t klen = (size_t)(eq - p);
        int match = (klen == nlen && strncmp(p, name, nlen) == 0);
        const char *v = eq + 1;
        if (*v == '"') {
            v++;
            const char *end = strchr(v, '"');
            if (!end) {
                return match ? v : NULL;
            }
            if (match) {
                return eq + 1; /* points at opening quote */
            }
            p = end + 1;
        } else {
            const char *end = v;
            while (*end && *end != ',') {
                end++;
            }
            if (match) {
                return v;
            }
            p = end;
        }
    }
    return NULL;
}

static char *attr_value(const char *attrs, const char *name) {
    const char *v = find_attr(attrs, name);
    if (!v) {
        return NULL;
    }
    if (*v == '"') {
        v++;
        const char *end = strchr(v, '"');
        if (!end) {
            return xstrdup(v);
        }
        return xstrndup(v, (size_t)(end - v));
    }
    const char *end = v;
    while (*end && *end != ',') {
        end++;
    }
    char *s = xstrndup(v, (size_t)(end - v));
    char *t = str_trim(s);
    if (t != s) {
        char *d = xstrdup(t);
        free(s);
        return d;
    }
    return s;
}

static int parse_byterange_value(const char *s, int64_t *length, int64_t *offset, int *has_offset) {
    if (!s || !*s) {
        return -1;
    }
    char *end = NULL;
    long long n = strtoll(s, &end, 10);
    if (end == s || n < 0) {
        return -1;
    }
    *length = (int64_t)n;
    *has_offset = 0;
    *offset = -1;
    if (*end == '@') {
        long long o = strtoll(end + 1, &end, 10);
        if (o < 0) {
            return -1;
        }
        *offset = (int64_t)o;
        *has_offset = 1;
    }
    return 0;
}

static int parse_iv_attr(const char *ivs, unsigned char iv[16]) {
    return hex_decode(ivs, iv, 16);
}

int playlist_parse(const char *text, const char *base_url, Playlist *out,
                   char *err, size_t errlen) {
    playlist_init(out);
    if (!text) {
        return set_err(err, errlen, "empty playlist");
    }
    if (strncmp(text, "\xEF\xBB\xBF", 3) == 0) {
        text += 3;
    }

    int saw_header = 0;
    int64_t pending_bandwidth = 0;
    int have_stream_inf = 0;
    double pending_duration = -1;
    int have_extinf = 0;
    int pending_br = 0;
    int64_t pending_br_len = 0;
    int64_t pending_br_off = -1;
    int pending_br_has_off = 0;

    KeyMethod cur_method = KEY_NONE;
    char *cur_key_uri = NULL;
    unsigned char cur_iv[16];
    int cur_has_iv = 0;
    memset(cur_iv, 0, 16);

    char *cur_map_uri = NULL;
    int cur_map_br = 0;
    int64_t cur_map_br_len = 0;
    int64_t cur_map_br_off = 0;

    uint64_t seq = 0;
    int seq_set = 0;

    /* last byterange end per URI for implicit offsets */
    typedef struct {
        char *uri;
        int64_t next_off;
    } RangeCursor;
    RangeCursor *cursors = NULL;
    int cursor_count = 0;

    const char *p = text;
    char linebuf[8192];

    while (*p) {
        const char *nl = strchr(p, '\n');
        size_t llen = nl ? (size_t)(nl - p) : strlen(p);
        if (llen >= sizeof(linebuf)) {
            llen = sizeof(linebuf) - 1;
        }
        memcpy(linebuf, p, llen);
        linebuf[llen] = '\0';
        if (llen && linebuf[llen - 1] == '\r') {
            linebuf[llen - 1] = '\0';
        }
        p = nl ? nl + 1 : p + strlen(p);

        char *line = str_trim(linebuf);
        if (*line == '\0') {
            continue;
        }

        if (!saw_header) {
            if (strcmp(line, "#EXTM3U") == 0) {
                saw_header = 1;
                continue;
            }
            free(cur_key_uri);
            free(cur_map_uri);
            for (int i = 0; i < cursor_count; i++) {
                free(cursors[i].uri);
            }
            free(cursors);
            playlist_free(out);
            return set_err(err, errlen, "playlist missing #EXTM3U header");
        }

        if (line[0] != '#') {
            if (have_stream_inf) {
                out->is_master = 1;
                out->variants = xrealloc(out->variants, sizeof(Variant) * (size_t)(out->variant_count + 1));
                out->variants[out->variant_count].uri = xstrdup(line);
                out->variants[out->variant_count].bandwidth = pending_bandwidth;
                out->variant_count++;
                have_stream_inf = 0;
                pending_bandwidth = 0;
                continue;
            }

            Segment seg;
            memset(&seg, 0, sizeof(seg));
            seg.uri = xstrdup(line);
            seg.url = resolve_or_copy(base_url, line);
            seg.duration = have_extinf ? pending_duration : 0;
            seg.media_sequence = seq;
            seg.method = cur_method;
            if (cur_key_uri) {
                seg.key_uri = xstrdup(cur_key_uri);
                seg.key_url = resolve_or_copy(base_url, cur_key_uri);
            }
            if (cur_method == KEY_AES128) {
                if (cur_has_iv) {
                    memcpy(seg.iv, cur_iv, 16);
                    seg.has_explicit_iv = 1;
                } else {
                    iv_from_media_sequence(seq, seg.iv);
                    seg.has_explicit_iv = 0;
                }
            }
            if (cur_map_uri) {
                seg.map_uri = xstrdup(cur_map_uri);
                seg.map_url = resolve_or_copy(base_url, cur_map_uri);
                seg.map_has_byterange = cur_map_br;
                seg.map_byterange_length = cur_map_br_len;
                seg.map_byterange_offset = cur_map_br_off;
                out->has_map = 1;
            }
            if (pending_br) {
                seg.has_byterange = 1;
                seg.byterange_length = pending_br_len;
                if (pending_br_has_off) {
                    seg.byterange_offset = pending_br_off;
                } else {
                    int64_t off = 0;
                    for (int i = 0; i < cursor_count; i++) {
                        if (strcmp(cursors[i].uri, line) == 0) {
                            off = cursors[i].next_off;
                            break;
                        }
                    }
                    seg.byterange_offset = off;
                }
                int found = 0;
                for (int i = 0; i < cursor_count; i++) {
                    if (strcmp(cursors[i].uri, line) == 0) {
                        cursors[i].next_off = seg.byterange_offset + seg.byterange_length;
                        found = 1;
                        break;
                    }
                }
                if (!found) {
                    cursors = xrealloc(cursors, sizeof(RangeCursor) * (size_t)(cursor_count + 1));
                    cursors[cursor_count].uri = xstrdup(line);
                    cursors[cursor_count].next_off = seg.byterange_offset + seg.byterange_length;
                    cursor_count++;
                }
            }

            out->segments = xrealloc(out->segments, sizeof(Segment) * (size_t)(out->segment_count + 1));
            out->segments[out->segment_count++] = seg;
            seq++;
            have_extinf = 0;
            pending_duration = -1;
            pending_br = 0;
            continue;
        }

        if (str_starts_with(line, "#EXT-X-STREAM-INF:")) {
            out->is_master = 1;
            have_stream_inf = 1;
            char *bw = attr_value(line + strlen("#EXT-X-STREAM-INF:"), "BANDWIDTH");
            pending_bandwidth = bw ? strtoll(bw, NULL, 10) : 0;
            free(bw);
            continue;
        }
        if (str_starts_with(line, "#EXT-X-MEDIA-SEQUENCE:")) {
            seq = (uint64_t)strtoull(line + strlen("#EXT-X-MEDIA-SEQUENCE:"), NULL, 10);
            seq_set = 1;
            out->media_sequence = seq;
            continue;
        }
        if (strcmp(line, "#EXT-X-ENDLIST") == 0) {
            out->has_endlist = 1;
            continue;
        }
        if (str_starts_with(line, "#EXTINF:")) {
            pending_duration = strtod(line + strlen("#EXTINF:"), NULL);
            have_extinf = 1;
            continue;
        }
        if (str_starts_with(line, "#EXT-X-BYTERANGE:")) {
            if (parse_byterange_value(line + strlen("#EXT-X-BYTERANGE:"),
                                      &pending_br_len, &pending_br_off, &pending_br_has_off) != 0) {
                free(cur_key_uri);
                free(cur_map_uri);
                for (int i = 0; i < cursor_count; i++) {
                    free(cursors[i].uri);
                }
                free(cursors);
                playlist_free(out);
                return set_err(err, errlen, "invalid EXT-X-BYTERANGE");
            }
            pending_br = 1;
            continue;
        }
        if (str_starts_with(line, "#EXT-X-KEY:")) {
            const char *attrs = line + strlen("#EXT-X-KEY:");
            char *method = attr_value(attrs, "METHOD");
            char *uri = attr_value(attrs, "URI");
            char *ivs = attr_value(attrs, "IV");
            if (!method) {
                free(method);
                free(uri);
                free(ivs);
                free(cur_key_uri);
                free(cur_map_uri);
                for (int i = 0; i < cursor_count; i++) {
                    free(cursors[i].uri);
                }
                free(cursors);
                playlist_free(out);
                return set_err(err, errlen, "EXT-X-KEY missing METHOD");
            }
            if (str_eq_ci(method, "NONE")) {
                cur_method = KEY_NONE;
                free(cur_key_uri);
                cur_key_uri = NULL;
                cur_has_iv = 0;
            } else if (str_eq_ci(method, "AES-128")) {
                cur_method = KEY_AES128;
                free(cur_key_uri);
                cur_key_uri = uri ? xstrdup(uri) : NULL;
                if (!cur_key_uri) {
                    free(method);
                    free(uri);
                    free(ivs);
                    free(cur_map_uri);
                    for (int i = 0; i < cursor_count; i++) {
                        free(cursors[i].uri);
                    }
                    free(cursors);
                    playlist_free(out);
                    return set_err(err, errlen, "AES-128 EXT-X-KEY missing URI");
                }
                if (ivs) {
                    if (parse_iv_attr(ivs, cur_iv) != 0) {
                        free(method);
                        free(uri);
                        free(ivs);
                        free(cur_key_uri);
                        free(cur_map_uri);
                        for (int i = 0; i < cursor_count; i++) {
                            free(cursors[i].uri);
                        }
                        free(cursors);
                        playlist_free(out);
                        return set_err(err, errlen, "invalid EXT-X-KEY IV");
                    }
                    cur_has_iv = 1;
                } else {
                    cur_has_iv = 0;
                }
            } else if (str_eq_ci(method, "SAMPLE-AES") || str_eq_ci(method, "SAMPLE-AES-CTR")) {
                free(method);
                free(uri);
                free(ivs);
                free(cur_key_uri);
                free(cur_map_uri);
                for (int i = 0; i < cursor_count; i++) {
                    free(cursors[i].uri);
                }
                free(cursors);
                playlist_free(out);
                return set_err(err, errlen, "SAMPLE-AES encryption is not supported");
            } else {
                char msg[128];
                snprintf(msg, sizeof(msg), "unsupported EXT-X-KEY METHOD=%s", method);
                free(method);
                free(uri);
                free(ivs);
                free(cur_key_uri);
                free(cur_map_uri);
                for (int i = 0; i < cursor_count; i++) {
                    free(cursors[i].uri);
                }
                free(cursors);
                playlist_free(out);
                return set_err(err, errlen, msg);
            }
            free(method);
            free(uri);
            free(ivs);
            continue;
        }
        if (str_starts_with(line, "#EXT-X-MAP:")) {
            const char *attrs = line + strlen("#EXT-X-MAP:");
            char *uri = attr_value(attrs, "URI");
            char *br = attr_value(attrs, "BYTERANGE");
            if (!uri) {
                free(br);
                free(cur_key_uri);
                free(cur_map_uri);
                for (int i = 0; i < cursor_count; i++) {
                    free(cursors[i].uri);
                }
                free(cursors);
                playlist_free(out);
                return set_err(err, errlen, "EXT-X-MAP missing URI");
            }
            free(cur_map_uri);
            cur_map_uri = uri;
            cur_map_br = 0;
            cur_map_br_len = 0;
            cur_map_br_off = 0;
            if (br) {
                int has_off = 0;
                if (parse_byterange_value(br, &cur_map_br_len, &cur_map_br_off, &has_off) != 0) {
                    free(br);
                    free(cur_key_uri);
                    free(cur_map_uri);
                    for (int i = 0; i < cursor_count; i++) {
                        free(cursors[i].uri);
                    }
                    free(cursors);
                    playlist_free(out);
                    return set_err(err, errlen, "invalid EXT-X-MAP BYTERANGE");
                }
                cur_map_br = 1;
                if (!has_off) {
                    cur_map_br_off = 0;
                }
                free(br);
            }
            continue;
        }
        /* ignore other tags, including EXT-X-I-FRAME-STREAM-INF, EXT-X-MEDIA, DISCONTINUITY */
    }

    free(cur_key_uri);
    free(cur_map_uri);
    for (int i = 0; i < cursor_count; i++) {
        free(cursors[i].uri);
    }
    free(cursors);

    if (!saw_header) {
        playlist_free(out);
        return set_err(err, errlen, "playlist missing #EXTM3U header");
    }
    if (!seq_set) {
        out->media_sequence = 0;
    }
    if (out->is_master) {
        out->chosen_variant = playlist_select_best(out);
        if (out->chosen_variant < 0) {
            playlist_free(out);
            return set_err(err, errlen, "master playlist has no variants");
        }
    } else if (out->segment_count == 0) {
        playlist_free(out);
        return set_err(err, errlen, "media playlist has no segments");
    }
    return 0;
}
