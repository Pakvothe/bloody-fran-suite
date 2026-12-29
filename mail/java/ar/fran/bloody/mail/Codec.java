package ar.fran.bloody.mail;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Base64;

/** Attachments are decoded from file to file, so their size does not matter for memory. */
final class Codec {
    private Codec() {}

    static void decode(InputStream in, String encoding, File to) throws IOException {
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(to))) {
            if ("base64".equalsIgnoreCase(encoding)) base64(in, out);
            else if ("quoted-printable".equalsIgnoreCase(encoding)) quoted(new BufferedInputStream(in), out);
            else copy(in, out);
        }
    }

    static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] b = new byte[8192];
        for (int n; (n = in.read(b)) > 0;) out.write(b, 0, n);
    }

    static void copy(File from, OutputStream out) throws IOException {
        try (InputStream in = new FileInputStream(from)) {
            copy(in, out);
        }
    }

    /** Skips whatever is not base64 and keeps what a cut or unpadded ending allows. */
    private static void base64(InputStream in, OutputStream out) throws IOException {
        byte[] b = new byte[8192], clean = new byte[8196];
        int held = 0;
        for (int n; (n = in.read(b)) > 0;) {
            for (int i = 0; i < n; i++) {
                byte c = b[i];
                if (c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '+' || c == '/') {
                    clean[held++] = c;
                    if (held == 8192) {
                        out.write(Base64.getDecoder().decode(java.util.Arrays.copyOf(clean, held)));
                        held = 0;
                    }
                } else if (c == '=') {
                    // Padding ends a group, and some senders then go on with another.
                    last(clean, held, out);
                    held = 0;
                }
            }
        }
        last(clean, held, out);
    }

    /** A group is four characters; one alone says nothing. */
    private static void last(byte[] clean, int held, OutputStream out) throws IOException {
        if (held % 4 == 1) held--;
        if (held > 0) out.write(Base64.getDecoder().decode(java.util.Arrays.copyOf(clean, held)));
    }

    private static void quoted(InputStream in, OutputStream out) throws IOException {
        for (int c = in.read(); c >= 0;) {
            if (c != '=') {
                out.write(c);
                c = in.read();
                continue;
            }
            int a = in.read();
            if (a == '\r') a = in.read();
            if (a == '\n') {
                c = in.read();
                continue;
            }
            int high = Character.digit(a, 16);
            if (high < 0) {
                out.write('=');
                c = a;
                continue;
            }
            int b = in.read(), low = Character.digit(b, 16);
            if (low < 0) {
                out.write('=');
                out.write(a);
                c = b;
                continue;
            }
            out.write(high << 4 | low);
            c = in.read();
        }
    }
}
