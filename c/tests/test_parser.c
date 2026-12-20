#include "test_common.h"

#include "parser.h"
#include "urlutil.h"
#include "util.h"

#include <stdio.h>
#include <string.h>

static void iv_hex(const unsigned char iv[16], char out[33]) {
    hex_encode(iv, 16, out);
}

static void test_url_resolve(void) {
    char out[512];
    CHECK(url_resolve("https://example.com/a/b/index.m3u8", "seg.ts", out, sizeof(out)) == 0);
    CHECK_EQ_STR(out, "https://example.com/a/b/seg.ts");

    CHECK(url_resolve("https://example.com/a/b/index.m3u8", "/media/root.ts", out, sizeof(out)) == 0);
    CHECK_EQ_STR(out, "https://example.com/media/root.ts");

    CHECK(url_resolve("https://example.com/a/b/index.m3u8",
                      "https://cdn.example.com/hls/abs-https.ts", out, sizeof(out)) == 0);
    CHECK_EQ_STR(out, "https://cdn.example.com/hls/abs-https.ts");

    CHECK(url_resolve("https://example.com/a/b/index.m3u8",
                      "//cdn.example.com/x.ts", out, sizeof(out)) == 0);
    CHECK_EQ_STR(out, "https://cdn.example.com/x.ts");

    CHECK(url_resolve("https://example.com/vod/pl.m3u8",
                      "clips/query.ts?token=abc123&n=1", out, sizeof(out)) == 0);
    CHECK_EQ_STR(out, "https://example.com/vod/clips/query.ts?token=abc123&n=1");

    CHECK(url_resolve("https://example.com/a/b/index.m3u8", "../c/x.ts", out, sizeof(out)) == 0);
    CHECK_EQ_STR(out, "https://example.com/a/c/x.ts");
}

static void test_inline_simple(void) {
    const char *text =
        "#EXTM3U\n"
        "#EXT-X-MEDIA-SEQUENCE:0\n"
        "#EXTINF:9.0,\n"
        "seg0.ts\n"
        "#EXTINF:9.0,\n"
        "seg1.ts\n"
        "#EXT-X-ENDLIST\n";
    Playlist pl;
    char err[128];
    CHECK(playlist_parse(text, "https://ex.com/v/index.m3u8", &pl, err, sizeof(err)) == 0);
    CHECK_EQ_INT(pl.is_master, 0);
    CHECK_EQ_INT(pl.has_endlist, 1);
    CHECK_EQ_INT(pl.segment_count, 2);
    CHECK_EQ_STR(pl.segments[0].uri, "seg0.ts");
    CHECK_EQ_STR(pl.segments[0].url, "https://ex.com/v/seg0.ts");
    playlist_free(&pl);
}

static void parse_fixture(const char *name, const char *base, Playlist *pl, int expect_ok) {
    char path[1024];
    testdata_path(path, sizeof(path), name);
    char *text = read_all(path);
    if (!text) {
        fprintf(stderr, "skip missing fixture %s\n", path);
        playlist_init(pl);
        return;
    }
    char err[256];
    int rc = playlist_parse(text, base, pl, err, sizeof(err));
    free(text);
    if (expect_ok) {
        if (rc != 0) {
            fprintf(stderr, "parse %s failed: %s\n", name, err);
        }
        CHECK(rc == 0);
    } else {
        CHECK(rc != 0);
    }
}

static void test_testdata(void) {
    Playlist pl;
    char ivs[33];

    parse_fixture("media_simple.m3u8", "https://example.com/vod/index.m3u8", &pl, 1);
    if (pl.segment_count) {
        CHECK_EQ_INT(pl.is_master, 0);
        CHECK_EQ_INT(pl.has_endlist, 1);
        CHECK_EQ_INT(pl.media_sequence, 0);
        CHECK_EQ_INT(pl.segment_count, 3);
        CHECK_EQ_STR(pl.segments[0].uri, "seg0.ts");
        CHECK_EQ_STR(pl.segments[2].uri, "seg2.ts");
        playlist_free(&pl);
    }

    parse_fixture("media_paths.m3u8", "https://example.com/vod/index.m3u8", &pl, 1);
    if (pl.segment_count) {
        CHECK_EQ_INT(pl.media_sequence, 10);
        CHECK_EQ_INT(pl.segment_count, 5);
        CHECK_EQ_STR(pl.segments[0].url, "https://example.com/vod/clips/rel.ts");
        CHECK_EQ_STR(pl.segments[1].url, "https://example.com/media/root.ts");
        CHECK_EQ_STR(pl.segments[2].url, "https://cdn.example.com/hls/abs-https.ts");
        CHECK_EQ_STR(pl.segments[3].url, "http://cdn.example.com/hls/abs-http.ts");
        CHECK_EQ_STR(pl.segments[4].url, "https://example.com/vod/clips/query.ts?token=abc123&n=1");
        CHECK_EQ_INT(pl.segments[0].media_sequence, 10);
        CHECK_EQ_INT(pl.segments[4].media_sequence, 14);
        playlist_free(&pl);
    }

    parse_fixture("master.m3u8", "https://example.com/master.m3u8", &pl, 1);
    if (pl.variant_count) {
        CHECK_EQ_INT(pl.is_master, 1);
        CHECK_EQ_INT(pl.variant_count, 3);
        CHECK_EQ_INT(pl.chosen_variant, 1);
        CHECK_EQ_INT(pl.variants[pl.chosen_variant].bandwidth, 2400000);
        CHECK_EQ_STR(pl.variants[pl.chosen_variant].uri, "high/index.m3u8");
        playlist_free(&pl);
    }

    parse_fixture("master_root_relative.m3u8", "https://example.com/dir/master.m3u8", &pl, 1);
    if (pl.variant_count) {
        CHECK_EQ_INT(pl.variants[pl.chosen_variant].bandwidth, 1500000);
        CHECK_EQ_STR(pl.variants[pl.chosen_variant].uri, "/path/index.m3u8");
        char resolved[256];
        CHECK(url_resolve("https://example.com/dir/master.m3u8",
                          pl.variants[pl.chosen_variant].uri, resolved, sizeof(resolved)) == 0);
        CHECK_EQ_STR(resolved, "https://example.com/path/index.m3u8");
        playlist_free(&pl);
    }

    parse_fixture("media_aes128_no_iv.m3u8", "https://example.com/vod/index.m3u8", &pl, 1);
    if (pl.segment_count) {
        CHECK_EQ_INT(pl.segment_count, 3);
        CHECK_EQ_INT(pl.segments[0].method, KEY_AES128);
        CHECK_EQ_STR(pl.segments[0].key_uri, "https://example.com/keys/enc.key");
        CHECK_EQ_INT(pl.segments[0].has_explicit_iv, 0);
        iv_hex(pl.segments[0].iv, ivs);
        CHECK_EQ_STR(ivs, "00000000000000000000000000000005");
        iv_hex(pl.segments[1].iv, ivs);
        CHECK_EQ_STR(ivs, "00000000000000000000000000000006");
        iv_hex(pl.segments[2].iv, ivs);
        CHECK_EQ_STR(ivs, "00000000000000000000000000000007");
        playlist_free(&pl);
    }

    parse_fixture("media_aes128_with_iv.m3u8", "https://example.com/vod/index.m3u8", &pl, 1);
    if (pl.segment_count) {
        CHECK_EQ_INT(pl.segment_count, 2);
        CHECK_EQ_INT(pl.segments[0].has_explicit_iv, 1);
        CHECK_EQ_STR(pl.segments[0].key_uri, "enc.key");
        CHECK_EQ_STR(pl.segments[0].key_url, "https://example.com/vod/enc.key");
        iv_hex(pl.segments[0].iv, ivs);
        CHECK_EQ_STR(ivs, "0123456789abcdef0123456789abcdef");
        iv_hex(pl.segments[1].iv, ivs);
        CHECK_EQ_STR(ivs, "0123456789abcdef0123456789abcdef");
        playlist_free(&pl);
    }

    parse_fixture("media_aes128_rotate.m3u8", "https://example.com/vod/index.m3u8", &pl, 1);
    if (pl.segment_count) {
        CHECK_EQ_INT(pl.segment_count, 4);
        CHECK_EQ_INT(pl.segments[0].method, KEY_AES128);
        CHECK_EQ_STR(pl.segments[0].key_uri, "key1.bin");
        iv_hex(pl.segments[0].iv, ivs);
        CHECK_EQ_STR(ivs, "00000000000000000000000000000000");
        iv_hex(pl.segments[1].iv, ivs);
        CHECK_EQ_STR(ivs, "00000000000000000000000000000001");
        CHECK_EQ_STR(pl.segments[2].key_uri, "key2.bin");
        CHECK_EQ_INT(pl.segments[2].has_explicit_iv, 1);
        iv_hex(pl.segments[2].iv, ivs);
        CHECK_EQ_STR(ivs, "00000000000000000000000000000001");
        CHECK_EQ_INT(pl.segments[3].method, KEY_NONE);
        playlist_free(&pl);
    }

    parse_fixture("media_map_fmp4.m3u8", "https://example.com/vod/index.m3u8", &pl, 1);
    if (pl.segment_count) {
        CHECK_EQ_INT(pl.has_map, 1);
        CHECK_EQ_INT(pl.segment_count, 3);
        CHECK_EQ_STR(pl.segments[0].map_uri, "init.mp4");
        CHECK_EQ_STR(pl.segments[0].map_url, "https://example.com/vod/init.mp4");
        CHECK_EQ_STR(pl.segments[2].uri, "seg2.mp4");
        playlist_free(&pl);
    }

    parse_fixture("media_byterange.m3u8", "https://example.com/vod/index.m3u8", &pl, 1);
    if (pl.segment_count) {
        CHECK_EQ_INT(pl.segment_count, 3);
        CHECK_EQ_INT(pl.segments[0].has_byterange, 1);
        CHECK_EQ_INT(pl.segments[0].byterange_length, 75232);
        CHECK_EQ_INT(pl.segments[0].byterange_offset, 0);
        CHECK_EQ_INT(pl.segments[1].byterange_length, 82112);
        CHECK_EQ_INT(pl.segments[1].byterange_offset, 75232);
        CHECK_EQ_INT(pl.segments[2].byterange_length, 69864);
        CHECK_EQ_INT(pl.segments[2].byterange_offset, 200000);
        playlist_free(&pl);
    }

    parse_fixture("media_sample_aes.m3u8", "https://example.com/vod/index.m3u8", &pl, 0);

    parse_fixture("media_live_no_endlist.m3u8", "https://example.com/live/index.m3u8", &pl, 1);
    if (pl.segment_count) {
        CHECK_EQ_INT(pl.has_endlist, 0);
        CHECK_EQ_INT(pl.media_sequence, 100);
        CHECK_EQ_INT(pl.segment_count, 3);
        CHECK_EQ_STR(pl.segments[0].uri, "live100.ts");
        playlist_free(&pl);
    }
}

int main(void) {
    test_url_resolve();
    test_inline_simple();
    test_testdata();
    if (g_fails) {
        fprintf(stderr, "%d/%d checks failed\n", g_fails, g_checks);
        return 1;
    }
    printf("parser: %d checks passed\n", g_checks);
    return 0;
}
