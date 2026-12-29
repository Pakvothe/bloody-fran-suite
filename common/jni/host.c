// PC harness: `host OP` reads one request per line and prints the answers, to compare the 64 and 32-bit builds.
// `host OP hex` is for binary ops: requests and answers are written in hexadecimal.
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
        uint32_t n = (uint32_t) strlen(line);
        int hex = argc > 2;
        static uint8_t bytes[32768];
        if (hex) {
            n /= 2;
            for (uint32_t i = 0; i < n; i++) sscanf(line + 2 * i, "%2hhx", &bytes[i]);
        }
        int32_t r = core_call(op, hex ? bytes : (const uint8_t *) line, n, out, sizeof out);
        printf("%s -> %d ", line, r);
        if (hex) for (int32_t i = 0; i < r; i++) printf("%02x", out[i]);
        else printf("%.*s", r > 0 ? r : 0, (char *) out);
        printf("\n");
    }
}
