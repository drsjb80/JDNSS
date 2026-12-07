package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Logger;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;

// final: the constructor validates its arguments and throws, and a subclass
// could otherwise capture a half-built instance (SpotBugs CT_CONSTRUCTOR_THROW).
final class TCPThread implements Runnable {
    /*
    RFC 7766 section 6.2.3: servers should time out idle TCP connections,
    on the order of seconds.  Without a limit, a client that connects and
    sends nothing holds a worker thread forever, and with a fixed pool of
    ten threads, ten such clients stop all TCP service.
    */
    static final int DEFAULT_READ_TIMEOUT_MILLIS = 10_000;
    private static final long NANOS_PER_MILLI = 1_000_000L;

    private final Socket socket;
    private final Logger logger = JDNSS.logger;
    private final QueryHandler handler;
    private final int readTimeoutMillis;

    /**
     * @param socket the socket to talk to
     */
    TCPThread(Socket socket) { this(socket, new AuthoritativeQueryHandler()); }

    /**
     * @param socket the socket to talk to
     * @param handler decides what the response is
     */
    TCPThread(Socket socket, QueryHandler handler) {
        this(socket, handler, DEFAULT_READ_TIMEOUT_MILLIS);
    }

    /**
     * @param socket the socket to talk to
     * @param handler decides what the response is
     * @param readTimeoutMillis how long the client has to send its whole query
     */
    TCPThread(Socket socket, QueryHandler handler, int readTimeoutMillis) {
        if (readTimeoutMillis <= 0) {
            throw new IllegalArgumentException("read timeout must be positive");
        }
        this.socket = socket;
        this.handler = handler;
        this.readTimeoutMillis = readTimeoutMillis;
    }

    private int getLength(final InputStream is, final long deadline) throws IOException {
        // in TCP, the first two bytes signify the length of the request
        byte buffer[] = readFully(is, 2, deadline);

        return Utils.addThem(buffer[0], buffer[1]);
    }

    private byte[] readQuery(final InputStream is) throws IOException {
        // One deadline for the whole query, so a client sending one byte
        // at a time can't keep resetting the clock.
        long deadline = System.nanoTime() + readTimeoutMillis * NANOS_PER_MILLI;
        return readFully(is, getLength(is, deadline), deadline);
    }

    private byte[] readFully(final InputStream is, final int length, final long deadline)
            throws IOException {
        byte[] buffer = new byte[length];
        int offset = 0;
        while (offset < length) {
            socket.setSoTimeout(millisUntil(deadline));
            int count = is.read(buffer, offset, length - offset);
            if (count == -1) {
                throw new EOFException("Expected " + length + " bytes, read " + offset);
            }
            offset += count;
        }
        return buffer;
    }

    private static int millisUntil(final long deadline) throws SocketTimeoutException {
        long remaining = (deadline - System.nanoTime()) / NANOS_PER_MILLI;
        if (remaining <= 0) {
            throw new SocketTimeoutException("client did not send its query in time");
        }
        return (int) Math.min(remaining, Integer.MAX_VALUE);
    }

    /**
     * The reply to send.  An unexpected failure is a bug in JDNSS: it is
     * logged, and the client gets SERVFAIL instead of a closed connection.
     * AssertionError is caught too: with assertions on, one of our own
     * internal checks failing is just as much a bug.
     */
    private byte[] answer(final byte[] request) {
        try {
            final Query q = Query.parse(request, String.valueOf(socket.getInetAddress()));
            return handler.handle(q, socket.getInetAddress(), false);
        } catch (NotAQueryException e) {
            throw e; // no reply at all: see run()
        } catch (RuntimeException | AssertionError e) {
            logger.error("Failed to answer a query from {}", socket.getInetAddress(), e);
            return ResolverReply.headerOnly(request, ErrorCodes.SERVFAIL.code);
        }
    }

    private void sendResponse(final OutputStream os, final byte[] request) throws IOException {
        byte b[] = answer(request);

        byte buffer[] = new byte[2];
        int count = b.length;
        buffer[0] = Utils.getByte(count, 2);
        buffer[1] = Utils.getByte(count, 1);

        os.write(Utils.combine(buffer, b));
    }

    public void run() {
        logger.traceEntry();

        // try-with-resources closes the socket (and with it both streams)
        // however we leave, so failed or timed-out connections don't leak.
        try (Socket connection = socket) {
            InputStream is = connection.getInputStream();
            OutputStream os = connection.getOutputStream();
            sendResponse(os, readQuery(is));
        } catch (SocketTimeoutException | EOFException e) {
            // Slow or vanished clients are routine, not server errors.
            logger.debug("Dropping TCP client {}: {}", socket.getInetAddress(), e.getMessage());
        } catch (NotAQueryException e) {
            // Not a query (too short, or a response): no reply, on purpose.
            logger.debug("Ignoring message from {}: {}", socket.getInetAddress(), e.getMessage());
        } catch (IOException ioe) {
            logger.catching(ioe);
        }
    }
}
