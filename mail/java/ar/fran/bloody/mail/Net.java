package ar.fran.bloody.mail;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * A TLS connection, never anything else: the certificate chain is checked against the system's authorities and the
 * name in it against the host asked for. Reading is buffered here; writing is buffered until {@link #flush}.
 */
final class Net implements Closeable {
    static final int CONNECT_MS = 20_000, READ_MS = 30_000;

    private final SSLSocket socket;
    private final Socket plain;
    private InputStream in;
    private OutputStream out;
    private final byte[] buffer = new byte[8192];
    private int at, end, wait = READ_MS;
    private Inflater inflater;
    private Deflater deflater;

    private Net(SSLSocket socket, Socket plain) throws IOException {
        this.plain = plain;
        this.socket = socket;
        in = socket.getInputStream();
        out = new java.io.BufferedOutputStream(socket.getOutputStream(), 8192);
    }

    static Net open(String host, int port) throws IOException {
        Socket plain = new Socket();
        SSLSocket tls = null;
        try {
            plain.connect(new InetSocketAddress(host, port), CONNECT_MS);
            plain.setSoTimeout(READ_MS);
            tls = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(plain, host, port, true);
            SSLParameters p = tls.getSSLParameters();
            // Without this an SSLSocket accepts a valid certificate made out to anyone.
            p.setEndpointIdentificationAlgorithm("HTTPS");
            tls.setSSLParameters(p);
            tls.startHandshake();
            return new Net(tls, plain);
        } catch (IOException | RuntimeException e) {
            try {
                if (tls != null) tls.close();
                plain.close();
            } catch (IOException ignored) { /* the first error is the one that counts */ }
            if (e instanceof IOException) throw (IOException) e;
            throw new IOException("Cannot connect", e);
        }
    }

    void timeout(int ms) throws IOException {
        socket.setSoTimeout(ms);
        wait = ms;
    }

    /** From here on both directions are DEFLATE (RFC 4978). */
    void compress() throws IOException {
        if (at != end) throw new IOException("Data before compression");
        inflater = new Inflater(true);
        deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
        in = new InflaterInputStream(in, inflater, 4096);
        out = new DeflaterOutputStream(out, deflater, 4096, true);
    }

    private void fill() throws IOException {
        if (at < end) return;
        int n = in.read(buffer, 0, buffer.length);
        if (n <= 0) throw new EOFException("The server closed the connection");
        at = 0;
        end = n;
    }

    /** One line without its CRLF, as bytes. */
    byte[] line(int most) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream(128);
        long since = 0;
        while (true) {
            fill();
            // Every byte restarts the socket's timeout: a line that arrives in drops has a limit of its own.
            long now = System.nanoTime();
            if (since == 0) since = now;
            else if (now - since > wait * 4_000_000L) throw new IOException("The server is too slow");
            int i = at;
            while (i < end && buffer[i] != '\n') i++;
            if (line.size() + (i - at) > most) throw new IOException("Line too long");
            line.write(buffer, at, i - at);
            if (i < end) {
                at = i + 1;
                break;
            }
            at = end;
        }
        byte[] all = line.toByteArray();
        int n = all.length;
        return n > 0 && all[n - 1] == '\r' ? java.util.Arrays.copyOf(all, n - 1) : all;
    }

    /** Exactly {@code count} bytes into {@code to}; a null {@code to} throws them away. */
    void copy(long count, OutputStream to) throws IOException {
        while (count > 0) {
            fill();
            int n = (int) Math.min(count, end - at);
            if (to != null) to.write(buffer, at, n);
            at += n;
            count -= n;
        }
    }

    synchronized void write(byte[] bytes) throws IOException { out.write(bytes); }

    synchronized void write(byte[] bytes, int from, int length) throws IOException { out.write(bytes, from, length); }

    synchronized void flush() throws IOException { out.flush(); }

    /**
     * Also from another thread, to stop one that is blocked reading. Only the socket under TLS: closing the other one
     * says goodbye over the network, which Android forbids on the main thread.
     */
    @Override public void close() {
        try {
            plain.shutdownInput();
            plain.shutdownOutput();
        } catch (IOException ignored) { /* already gone */ }
        try {
            plain.close();
        } catch (IOException ignored) { /* already gone */ }
    }

    /** Frees the native memory of compression; only from the thread that reads, when done. */
    synchronized void release() {
        close();
        try {
            socket.close();
        } catch (IOException ignored) { /* nobody is there to be told */ }
        if (inflater != null) inflater.end();
        if (deflater != null) deflater.end();
        inflater = null;
        deflater = null;
    }
}
