// PC harness: `host OP` reads one request per line and prints the answers, to compare the 64 and 32-bit builds.
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "core.h"

int main(int argc, char **argv) {
    static char line[65536];
    static uint8_t out[65536];
    uint32_t op = argc > 1 ? (uint32_t) atoi(argv[1]) : 0;
    while (fgets(line, sizeof line, stdin)) {
        line[strcspn(line, "\n")] = 0;
        int32_t r = core_call(op, (const uint8_t *) line, (uint32_t) strlen(line), out, sizeof out);
        printf("%s -> %d %.*s\n", line, r, r > 0 ? r : 0, (char *) out);
    }
}
