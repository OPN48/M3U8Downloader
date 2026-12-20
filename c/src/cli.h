#ifndef M3U8_CLI_H
#define M3U8_CLI_H

#include <stddef.h>

typedef struct {
    const char *url;
    const char *out_dir;
    const char *name;
    int threads;
    char **headers;
    int header_count;
    long timeout_sec;
    int retries;
    int help;
} CliOptions;

void cli_print_help(const char *argv0);
int cli_parse(int argc, char **argv, CliOptions *opt, char *err, size_t errlen);
void cli_free(CliOptions *opt);

#endif
