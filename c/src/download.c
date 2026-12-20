#include "download.h"

#include "crypto.h"
#include "util.h"

#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

typedef struct {
    char *url;
    char *path;
    int has_range;
    int64_t range_off;
    int64_t range_len;
    KeyMethod method;
    char *key_url;
    unsigned char iv[16];
    int skip;
} Job;

typedef struct {
    char *url;
    unsigned char key[16];
} KeyCacheEntry;

typedef struct {
    Job *jobs;
    int job_count;
    int next_job;
    int failed;
    int completed;
    char err[512];
    const DownloadConfig *cfg;
    KeyCacheEntry *keys;
    int key_count;
    pthread_mutex_t mu;
} Pool;

static int fetch_key(Pool *pool, const char *url, unsigned char key[16], char *err, size_t errlen) {
    pthread_mutex_lock(&pool->mu);
    for (int i = 0; i < pool->key_count; i++) {
        if (strcmp(pool->keys[i].url, url) == 0) {
            memcpy(key, pool->keys[i].key, 16);
            pthread_mutex_unlock(&pool->mu);
            return 0;
        }
    }
    pthread_mutex_unlock(&pool->mu);

    HttpResponse resp;
    if (http_get_mem(&pool->cfg->http, url, 0, -1, &resp, err, errlen) != 0) {
        return -1;
    }
    if (resp.len != 16) {
        snprintf(err, errlen, "AES-128 key %s is %zu bytes, expected 16", url, resp.len);
        http_response_free(&resp);
        return -1;
    }

    pthread_mutex_lock(&pool->mu);
    pool->keys = xrealloc(pool->keys, sizeof(KeyCacheEntry) * (size_t)(pool->key_count + 1));
    pool->keys[pool->key_count].url = xstrdup(url);
    memcpy(pool->keys[pool->key_count].key, resp.data, 16);
    memcpy(key, resp.data, 16);
    pool->key_count++;
    pthread_mutex_unlock(&pool->mu);
    http_response_free(&resp);
    return 0;
}

static int decrypt_file_if_needed(Pool *pool, Job *job, const char *cipher_path,
                                char *err, size_t errlen) {
    if (job->method != KEY_AES128) {
        return 0;
    }
    unsigned char key[16];
    if (fetch_key(pool, job->key_url, key, err, errlen) != 0) {
        return -1;
    }
    size_t in_len = 0;
    unsigned char *in = (unsigned char *)read_file(cipher_path, &in_len);
    if (!in) {
        snprintf(err, errlen, "cannot read %s for decrypt", cipher_path);
        return -1;
    }
    unsigned char *plain = NULL;
    size_t plain_len = 0;
    int rc = aes128_cbc_decrypt(key, job->iv, in, in_len, &plain, &plain_len);
    free(in);
    if (rc != 0) {
        snprintf(err, errlen, "AES-128 decrypt failed for %s", cipher_path);
        return -1;
    }
    rc = write_file(job->path, plain, plain_len);
    free(plain);
    if (rc != 0) {
        snprintf(err, errlen, "cannot write decrypted %s", job->path);
        return -1;
    }
    unlink(cipher_path);
    return 0;
}

static void *worker(void *arg) {
    Pool *pool = arg;
    for (;;) {
        pthread_mutex_lock(&pool->mu);
        if (pool->failed || pool->next_job >= pool->job_count) {
            pthread_mutex_unlock(&pool->mu);
            break;
        }
        int idx = pool->next_job++;
        pthread_mutex_unlock(&pool->mu);

        Job *job = &pool->jobs[idx];
        if (job->skip) {
            pthread_mutex_lock(&pool->mu);
            pool->completed++;
            printf("[%d/%d] skip %s\n", pool->completed, pool->job_count, job->path);
            pthread_mutex_unlock(&pool->mu);
            continue;
        }

        char err[512];
        int64_t roff = job->has_range ? job->range_off : 0;
        int64_t rlen = job->has_range ? job->range_len : -1;
        char cipher_path[4096];
        const char *dest = job->path;
        if (job->method == KEY_AES128) {
            snprintf(cipher_path, sizeof(cipher_path), "%s.enc", job->path);
            dest = cipher_path;
        }
        if (http_get_file(&pool->cfg->http, job->url, roff, rlen, dest, err, sizeof(err)) != 0) {
            pthread_mutex_lock(&pool->mu);
            if (!pool->failed) {
                pool->failed = 1;
                snprintf(pool->err, sizeof(pool->err), "%s", err);
            }
            pthread_mutex_unlock(&pool->mu);
            break;
        }
        if (decrypt_file_if_needed(pool, job, dest, err, sizeof(err)) != 0) {
            pthread_mutex_lock(&pool->mu);
            if (!pool->failed) {
                pool->failed = 1;
                snprintf(pool->err, sizeof(pool->err), "%s", err);
            }
            pthread_mutex_unlock(&pool->mu);
            break;
        }
        pthread_mutex_lock(&pool->mu);
        pool->completed++;
        printf("[%d/%d] saved %s\n", pool->completed, pool->job_count, job->path);
        pthread_mutex_unlock(&pool->mu);
    }
    return NULL;
}

static char *make_seg_name(int index, const char *uri) {
    char *base = uri_basename(uri);
    char *name = xmalloc(strlen(base) + 16);
    sprintf(name, "%05d_%s", index, base);
    free(base);
    return name;
}

int download_playlist(const Playlist *pl, const DownloadConfig *cfg,
                      char ***paths_out, int *path_count,
                      char *err, size_t errlen) {
    if (mkdir_p(cfg->out_dir) != 0 || mkdir_p(cfg->seg_dir) != 0) {
        snprintf(err, errlen, "cannot create output directory");
        return -1;
    }

    /* Unique MAP downloads first, then segments. Merge order: map (when it changes) + segment. */
    int max_jobs = pl->segment_count * 2 + 4;
    Job *jobs = xmalloc(sizeof(Job) * (size_t)max_jobs);
    memset(jobs, 0, sizeof(Job) * (size_t)max_jobs);
    int job_count = 0;

    char **merge_paths = xmalloc(sizeof(char *) * (size_t)(pl->segment_count * 2 + 4));
    int merge_count = 0;

    char *last_map_url = NULL;
    char *last_map_path = NULL;
    int last_map_has_br = 0;
    int64_t last_map_off = 0;
    int64_t last_map_len = 0;
    int map_index = 0;

    for (int i = 0; i < pl->segment_count; i++) {
        const Segment *s = &pl->segments[i];
        int map_changed = 0;
        if (s->map_url) {
            map_changed = !last_map_url || strcmp(last_map_url, s->map_url) != 0 ||
                          last_map_has_br != s->map_has_byterange ||
                          last_map_off != s->map_byterange_offset ||
                          last_map_len != s->map_byterange_length;
        }
        if (map_changed) {
            char *mname = make_seg_name(map_index++, s->map_uri ? s->map_uri : "init.mp4");
            char mpath[4096];
            path_join(mpath, sizeof(mpath), cfg->seg_dir, mname);
            free(mname);

            Job *j = &jobs[job_count++];
            j->url = xstrdup(s->map_url);
            j->path = xstrdup(mpath);
            j->has_range = s->map_has_byterange;
            j->range_off = s->map_byterange_offset;
            j->range_len = s->map_byterange_length;
            j->method = s->method;
            j->key_url = s->key_url ? xstrdup(s->key_url) : NULL;
            memcpy(j->iv, s->iv, 16);
            if (file_exists(j->path) && file_size(j->path) > 0) {
                j->skip = 1;
            }
            free(last_map_path);
            last_map_path = xstrdup(j->path);
            free(last_map_url);
            last_map_url = xstrdup(s->map_url);
            last_map_has_br = s->map_has_byterange;
            last_map_off = s->map_byterange_offset;
            last_map_len = s->map_byterange_length;
            merge_paths[merge_count++] = xstrdup(last_map_path);
        }

        char *sname = make_seg_name(i, s->uri);
        char spath[4096];
        path_join(spath, sizeof(spath), cfg->seg_dir, sname);
        free(sname);

        Job *j = &jobs[job_count++];
        j->url = xstrdup(s->url);
        j->path = xstrdup(spath);
        j->has_range = s->has_byterange;
        j->range_off = s->byterange_offset;
        j->range_len = s->byterange_length;
        j->method = s->method;
        j->key_url = s->key_url ? xstrdup(s->key_url) : NULL;
        memcpy(j->iv, s->iv, 16);
        if (file_exists(j->path) && file_size(j->path) > 0) {
            j->skip = 1;
        }
        merge_paths[merge_count++] = xstrdup(j->path);
    }
    free(last_map_url);
    free(last_map_path);

    Pool pool;
    memset(&pool, 0, sizeof(pool));
    pool.jobs = jobs;
    pool.job_count = job_count;
    pool.cfg = cfg;
    pthread_mutex_init(&pool.mu, NULL);

    int threads = cfg->threads > 0 ? cfg->threads : 5;
    if (threads > job_count) {
        threads = job_count > 0 ? job_count : 1;
    }
    pthread_t *tids = xmalloc(sizeof(pthread_t) * (size_t)threads);
    for (int i = 0; i < threads; i++) {
        pthread_create(&tids[i], NULL, worker, &pool);
    }
    for (int i = 0; i < threads; i++) {
        pthread_join(tids[i], NULL);
    }
    free(tids);
    pthread_mutex_destroy(&pool.mu);

    for (int i = 0; i < pool.key_count; i++) {
        free(pool.keys[i].url);
    }
    free(pool.keys);

    int failed = pool.failed;
    if (failed) {
        snprintf(err, errlen, "%s", pool.err);
    }

    for (int i = 0; i < job_count; i++) {
        free(jobs[i].url);
        free(jobs[i].path);
        free(jobs[i].key_url);
    }
    free(jobs);

    if (failed) {
        for (int i = 0; i < merge_count; i++) {
            free(merge_paths[i]);
        }
        free(merge_paths);
        return -1;
    }

    *paths_out = merge_paths;
    *path_count = merge_count;
    return 0;
}
