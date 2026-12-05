package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Logger;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.Arrays;
import java.util.function.Predicate;

/**
 * Real UDP and TCP exchanges with an upstream server.
 *
 * About the timeout: JDNSS normally avoids timeouts, but a UDP packet can
 * simply be lost, and without a limit the waiting thread would block
 * forever.  The limit is one deadline for the whole exchange, so a stream
 * of junk packets (UDP) or a server sending one byte at a time (TCP)
 * cannot stretch it.
 *
 * Stateless apart from the timeout, so it is safe to share between threads.
 */
final class NetworkUpstreamTransport implements UpstreamTransport {
    private static final Logger logger = JDNSS.logger;

    // We advertise 1232 bytes in EDNS (the DNS Flag Day 2020 value) but read
    // more in case a server ignores that.  A reply cut off by this buffer
    // fails to parse and is ignored like any other bad packet.
    private static final int MAX_UDP_REPLY = 4096;
    private static final long NANOS_PER_MILLI = 1_000_000L;

    private final int timeoutMillis;

    NetworkUpstreamTransport(final int timeoutMillis) {
        if (timeoutMillis <= 0) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        this.timeoutMillis = timeoutMillis;
    }

    @Override
    public byte[] exchangeUdp(final byte[] query, final InetSocketAddress server,
                              final Predicate<byte[]> isExpectedReply) throws IOException {
        long deadline = System.nanoTime() + timeoutMillis * NANOS_PER_MILLI;

        // A new socket for every query: the OS picks a random ephemeral
        // source port, which (with the random ID) makes forged replies hard
        // to guess.  connect() makes the OS drop datagrams that don't come
        // from the server's address and port.
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.connect(server);
            socket.send(new DatagramPacket(query, query.length));

            byte[] buffer = new byte[MAX_UDP_REPLY];
            while (true) {
                socket.setSoTimeout(millisUntil(deadline, server));
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                socket.receive(packet);

                byte[] reply = Arrays.copyOf(packet.getData(), packet.getLength());
                if (isExpectedReply.test(reply)) {
                    return reply;
                }
                logger.debug("Ignoring a reply from {} that does not match our query", server);
            }
        }
    }

    @Override
    public byte[] exchangeTcp(final byte[] query, final InetSocketAddress server)
            throws IOException {
        long deadline = System.nanoTime() + timeoutMillis * NANOS_PER_MILLI;

        try (Socket socket = new Socket()) {
            socket.connect(server, timeoutMillis);

            // TCP messages start with a two-byte length (RFC 1035 section 4.2.2).
            byte[] framed = new byte[query.length + 2];
            framed[0] = (byte) (query.length >> 8);
            framed[1] = (byte) query.length;
            System.arraycopy(query, 0, framed, 2, query.length);
            OutputStream out = socket.getOutputStream();
            out.write(framed);
            out.flush();

            InputStream in = socket.getInputStream();
            byte[] length = readFully(socket, in, 2, deadline, server);
            int replyLength = ((length[0] & 0xff) << 8) | (length[1] & 0xff);
            return readFully(socket, in, replyLength, deadline, server);
        }
    }

    private static byte[] readFully(final Socket socket, final InputStream in, final int count,
                                    final long deadline, final InetSocketAddress server)
            throws IOException {
        byte[] buffer = new byte[count];
        int offset = 0;
        while (offset < count) {
            socket.setSoTimeout(millisUntil(deadline, server));
            int read = in.read(buffer, offset, count - offset);
            if (read == -1) {
                throw new EOFException(server + " closed the connection mid-reply");
            }
            offset += read;
        }
        return buffer;
    }

    /** Time left before the deadline; a timeout once it has passed. */
    private static int millisUntil(final long deadline, final InetSocketAddress server)
            throws SocketTimeoutException {
        long remaining = (deadline - System.nanoTime()) / NANOS_PER_MILLI;
        if (remaining <= 0) {
            throw new SocketTimeoutException("no reply from " + server + " in time");
        }
        return (int) Math.min(remaining, Integer.MAX_VALUE);
    }
}
