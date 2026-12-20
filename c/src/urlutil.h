#ifndef M3U8_URLUTIL_H
#define M3U8_URLUTIL_H

#include <stddef.h>

/* Resolve ref against base per RFC 3986 rules used by HLS playlists.
 * Supports absolute http(s), protocol-relative //, root-relative /, and relative.
 * Query strings on ref are preserved. Returns 0 on success. */
int url_resolve(const char *base, const char *ref, char *out, size_t outsz);

#endif
