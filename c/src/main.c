#include "cli.h"
#include "download.h"
#include "http.h"
#include "merge.h"
#include "parser.h"
#include "urlutil.h"
#include "util.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

static int fetch_playlist_text(const HttpConfig *http, const char *url,
                               char **text_out, char *final_url, size_t final_sz,
                               char *err, size_t errlen) {
    HttpResponse resp;
    if (http_get_mem(http, url, 0, -1, &resp, err, errlen) != 0) {
        return -1;
    }
    *text_out = xstrdup(resp.data ? (char *)resp.data : "");
    http_response_free(&resp);
    if (final_url && final_sz) {
        snprintf(final_url, final_sz, "%s", url);
    }
    return 0;
}

static int looks_like_fmp4(const Playlist *pl) {
    if (pl->has_map) {
        return 1;
    }
    for (int i = 0; i < pl->segment_count; i++) {
        const char *u = pl->segments[i].uri;
        if (str_ends_with_ci(u, ".m4s") || str_ends_with_ci(u, ".mp4") ||
            str_ends_with_ci(u, ".m4a") || str_ends_with_ci(u, ".m4v")) {
            return 1;
        }
    }
    return 0;
}

int main(int argc, char **argv) {
    CliOptions opt;
    char err[512];
    if (cli_parse(argc, argv, &opt, err, sizeof(err)) != 0) {
        fprintf(stderr, "error: %s\n", err);
        cli_print_help(argv[0]);
        cli_free(&opt);
        return 1;
    }
    if (opt.help || argc <= 1) {
        cli_print_help(argv[0]);
        cli_free(&opt);
        return opt.help || argc <= 1 ? 0 : 1;
    }
    if (!opt.url) {
        fprintf(stderr, "error: missing playlist URL (-u)\n");
        cli_print_help(argv[0]);
        cli_free(&opt);
        return 1;
    }

    http_global_init();

    HttpConfig http;
    memset(&http, 0, sizeof(http));
    http.headers = opt.headers;
    http.header_count = opt.header_count;
    http.timeout_sec = opt.timeout_sec;
    http.retries = opt.retries;

    char current_url[4096];
    snprintf(current_url, sizeof(current_url), "%s", opt.url);

    Playlist media;
    playlist_init(&media);
    int depth = 0;
    for (;;) {
        if (depth++ > 8) {
            fprintf(stderr, "error: too many nested master playlists\n");
            playlist_free(&media);
            http_global_cleanup();
            cli_free(&opt);
            return 1;
        }
        printf("GET %s\n", current_url);
        char *text = NULL;
        if (fetch_playlist_text(&http, current_url, &text, NULL, 0, err, sizeof(err)) != 0) {
            fprintf(stderr, "error: %s\n", err);
            free(text);
            playlist_free(&media);
            http_global_cleanup();
            cli_free(&opt);
            return 1;
        }
        Playlist pl;
        if (playlist_parse(text, current_url, &pl, err, sizeof(err)) != 0) {
            fprintf(stderr, "error: %s\n", err);
            free(text);
            playlist_free(&pl);
            playlist_free(&media);
            http_global_cleanup();
            cli_free(&opt);
            return 1;
        }
        free(text);
        if (!pl.is_master) {
            playlist_free(&media);
            media = pl;
            break;
        }
        int best = pl.chosen_variant;
        char next[4096];
        if (url_resolve(current_url, pl.variants[best].uri, next, sizeof(next)) != 0) {
            fprintf(stderr, "error: cannot resolve variant URL %s\n", pl.variants[best].uri);
            playlist_free(&pl);
            playlist_free(&media);
            http_global_cleanup();
            cli_free(&opt);
            return 1;
        }
        printf("master playlist: selected BANDWIDTH=%lld -> %s\n",
               (long long)pl.variants[best].bandwidth, next);
        snprintf(current_url, sizeof(current_url), "%s", next);
        playlist_free(&pl);
    }

    if (!media.has_endlist) {
        fprintf(stderr, "warning: playlist has no EXT-X-ENDLIST; downloading current snapshot only\n");
    }
    printf("media playlist: %d segments, MEDIA-SEQUENCE=%llu\n",
           media.segment_count, (unsigned long long)media.media_sequence);

    if (mkdir_p(opt.out_dir) != 0) {
        fprintf(stderr, "error: cannot create %s\n", opt.out_dir);
        playlist_free(&media);
        http_global_cleanup();
        cli_free(&opt);
        return 1;
    }

    char seg_dir[4096];
    path_join(seg_dir, sizeof(seg_dir), opt.out_dir, "segments");

    DownloadConfig dcfg;
    memset(&dcfg, 0, sizeof(dcfg));
    dcfg.out_dir = opt.out_dir;
    dcfg.seg_dir = seg_dir;
    dcfg.threads = opt.threads;
    dcfg.http = http;

    char **paths = NULL;
    int path_count = 0;
    if (download_playlist(&media, &dcfg, &paths, &path_count, err, sizeof(err)) != 0) {
        fprintf(stderr, "error: %s\n", err);
        playlist_free(&media);
        http_global_cleanup();
        cli_free(&opt);
        return 1;
    }

    int fmp4 = looks_like_fmp4(&media);
    char merged[4096];
    char final_path[4096];
    const char *merged_ext = fmp4 ? "mp4" : "ts";
    snprintf(merged, sizeof(merged), "%s/%s.merged.%s", opt.out_dir, opt.name, merged_ext);
    snprintf(final_path, sizeof(final_path), "%s/%s.%s", opt.out_dir, opt.name, fmp4 ? "mp4" : "ts");

    printf("merging %d files -> %s\n", path_count, merged);
    if (merge_concat((const char **)paths, path_count, merged) != 0) {
        fprintf(stderr, "error: merge failed\n");
        for (int i = 0; i < path_count; i++) {
            free(paths[i]);
        }
        free(paths);
        playlist_free(&media);
        http_global_cleanup();
        cli_free(&opt);
        return 1;
    }

    char mp4_path[4096];
    snprintf(mp4_path, sizeof(mp4_path), "%s/%s.mp4", opt.out_dir, opt.name);
    if (ffmpeg_available()) {
        printf("ffmpeg found: remuxing to %s\n", mp4_path);
        if (ffmpeg_remux(merged, mp4_path) == 0) {
            unlink(merged);
            printf("done: %s\n", mp4_path);
        } else {
            rename(merged, final_path);
            fprintf(stderr, "warning: ffmpeg remux failed; keeping %s\n", final_path);
            printf("done: %s\n", final_path);
        }
    } else {
        rename(merged, final_path);
        printf("done: %s\n", final_path);
        printf("hint: install ffmpeg to remux the merged file to MP4\n");
    }

    for (int i = 0; i < path_count; i++) {
        free(paths[i]);
    }
    free(paths);
    playlist_free(&media);
    http_global_cleanup();
    cli_free(&opt);
    return 0;
}
