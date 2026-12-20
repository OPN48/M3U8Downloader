# Shared HLS testdata

Playlist fixtures for every language CLI. Parsers should treat these as local files; segment URIs are not fetched here.

Copyright (c) cuba3. License: MITNC-1.0. See the repository root [`LICENSE`](../LICENSE).

URI resolution rules used below:

- Relative URI: resolve against the playlist URL.
- Root-relative URI (`/...`): resolve against the playlist origin (scheme + host + port).
- Absolute `http://` or `https://` URI: use as-is.
- Query strings stay attached to the segment URI.

Master playlist selection: pick the `EXT-X-STREAM-INF` variant with the highest `BANDWIDTH`.

AES-128 IV rules (RFC 8216):

- If `EXT-X-KEY` has `IV=0x...`, use that 16-byte IV for every segment covered by that key.
- If `IV` is omitted, the IV is the Media Sequence Number of the segment, encoded as a 128-bit big-endian integer.
- `METHOD=NONE` turns encryption off for following segments.
- `METHOD=SAMPLE-AES` is unsupported; parsers should reject the playlist.

Byte-range rules:

- `#EXT-X-BYTERANGE:<n>@<o>` is length `n` starting at offset `o`.
- `#EXT-X-BYTERANGE:<n>` with no offset starts at the byte immediately after the previous sub-range of the same URI.

## Files

### `media_simple.m3u8`

VOD media playlist with relative TS names.

- Type: media, VOD (`EXT-X-ENDLIST` present)
- `EXT-X-MEDIA-SEQUENCE`: `0`
- Segments: **3** — `seg0.ts`, `seg1.ts`, `seg2.ts`
- Encryption: none

### `media_paths.m3u8`

Media playlist mixing URI styles.

- Type: media, VOD
- `EXT-X-MEDIA-SEQUENCE`: `10`
- Segments: **5**
  1. `clips/rel.ts` (relative)
  2. `/media/root.ts` (root-relative)
  3. `https://cdn.example.com/hls/abs-https.ts` (absolute https)
  4. `http://cdn.example.com/hls/abs-http.ts` (absolute http)
  5. `clips/query.ts?token=abc123&n=1` (relative with query string)

### `master.m3u8`

Master playlist with three variants and relative child playlist names.

| BANDWIDTH | URI |
|-----------|-----|
| 800000 | `low/index.m3u8` |
| 2400000 | `high/index.m3u8` |
| 1400000 | `mid/index.m3u8` |

- Chosen variant: **highest BANDWIDTH = 2400000** → `high/index.m3u8`
- Child playlists are not included in this directory; parsers only need to select the URI.

### `master_root_relative.m3u8`

Master playlist whose child URIs are root-relative.

| BANDWIDTH | URI |
|-----------|-----|
| 500000 | `/low/index.m3u8` |
| 1500000 | `/path/index.m3u8` |

- Chosen variant: **highest BANDWIDTH = 1500000** → `/path/index.m3u8`
- Resolve `/path/index.m3u8` against the playlist origin, not the playlist path.

### `media_aes128_no_iv.m3u8`

AES-128 with a key URI and no `IV`.

- Type: media, VOD
- `EXT-X-MEDIA-SEQUENCE`: `5`
- Key: `METHOD=AES-128`, `URI="https://example.com/keys/enc.key"`
- Segments: **3** — `enc0.ts`, `enc1.ts`, `enc2.ts`
- IV for segment *i* (0-based): media sequence `5+i` as 16-byte big-endian
  - `enc0.ts` → `0x00000000000000000000000000000005`
  - `enc1.ts` → `0x00000000000000000000000000000006`
  - `enc2.ts` → `0x00000000000000000000000000000007`

### `media_aes128_with_iv.m3u8`

AES-128 with an explicit IV.

- Type: media, VOD
- `EXT-X-MEDIA-SEQUENCE`: `0`
- Key: `METHOD=AES-128`, `URI="enc.key"`, `IV=0x0123456789ABCDEF0123456789ABCDEF`
- Segments: **2** — `enc0.ts`, `enc1.ts`
- Both segments use IV `0x0123456789ABCDEF0123456789ABCDEF` (explicit IV wins over media sequence)

### `media_aes128_rotate.m3u8`

Key rotation: two `EXT-X-KEY` tags, then `METHOD=NONE`.

- Type: media, VOD
- `EXT-X-MEDIA-SEQUENCE`: `0`
- Segments: **4**
  1. `a.ts` — AES-128, `URI="key1.bin"`, no IV → IV = media sequence `0`
  2. `b.ts` — same key as `a.ts` → IV = media sequence `1`
  3. `c.ts` — AES-128, `URI="key2.bin"`, `IV=0x00000000000000000000000000000001`
  4. `d.ts` — `METHOD=NONE` (unencrypted)

### `media_map_fmp4.m3u8`

Fragmented MP4 playlist with an initialization map.

- Type: media, VOD
- `EXT-X-VERSION`: `7`
- Map: `EXT-X-MAP:URI="init.mp4"`
- Segments: **3** — `seg0.m4s`, `seg1.m4s`, `seg2.mp4`
- Parsers should record the map URI and apply it to the following segments.

### `media_byterange.m3u8`

Byte-range segments, with and without an explicit offset.

- Type: media, VOD
- Segments: **3**
  1. `file.ts` — length `75232`, offset `0` (explicit `@0`)
  2. `file.ts` — length `82112`, offset omitted → offset **75232** (continues the previous sub-range of `file.ts`)
  3. `other.ts` — length `69864`, offset `200000`

### `media_sample_aes.m3u8`

Unsupported encryption.

- Type: media, VOD
- Key: `METHOD=SAMPLE-AES`
- Segments: **2** — `seg0.ts`, `seg1.ts`
- Expected parse outcome: **reject** (SAMPLE-AES is not supported)

### `media_live_no_endlist.m3u8`

Media playlist without `EXT-X-ENDLIST`.

- Type: media, live / incomplete (no `EXT-X-ENDLIST`)
- `EXT-X-MEDIA-SEQUENCE`: `100`
- Segments: **3** — `live100.ts`, `live101.ts`, `live102.ts`
- Parsers may report the playlist as live; downloaders should not treat it as a finished VOD.

## `expected.json`

Machine-readable summary of the outcomes above.
