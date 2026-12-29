// PC harness: `host OP` reads one request per line and prints the answers, to compare the 64 and 32-bit builds.
// A line `hex:...` is a binary request, and its answer is printed in hex too.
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
        int hex = strncmp(line, "hex:", 4) == 0;
        static uint8_t binary[sizeof line / 2];
        const uint8_t *in = (const uint8_t *) line;
        uint32_t n = (uint32_t) strlen(line);
        if (hex) {
            unsigned byte;
            n = 0;
            for (const char *p = line + 4; sscanf(p, "%2x", &byte) == 1; p += 2) binary[n++] = (uint8_t) byte;
            in = binary;
        }
        int32_t r = core_call(op, in, n, out, sizeof out);
        printf("%s -> %d ", line, r);
        if (hex) for (int32_t i = 0; i < r; i++) printf("%02x", out[i]);
        else printf("%.*s", r > 0 ? r : 0, (char *) out);
        printf("\n");
    }
}
