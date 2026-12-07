package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Logger;

import javax.net.ssl.SSLServerSocketFactory;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;

class TCP extends Thread {
    private final Logger logger = JDNSS.logger;
    private final ServerSocket serverSocket;
    private final QueryHandler handler;
    private final Supplier<ExecutorService> poolFactory;

    /**
     * Binds the listening socket now, on the caller's thread, so a port
     * that is taken or privileged stops startup with a clear message.
     * Binding inside run() only logged the error from a background thread
     * while the rest of the server carried on without this listener.
     */
    static TCP listen(final String[] parts) {
        return listen(parts, new AuthoritativeQueryHandler(), TCP::fixedSizePool);
    }

    /**
     * @param poolFactory makes the executor that runs one task per
     *                    connection; the resolver uses virtual threads
     */
    static TCP listen(final String[] parts, final QueryHandler handler,
                      final Supplier<ExecutorService> poolFactory) {
        NetworkBinding binding = NetworkBinding.fromParts(parts);
        String type = parts[0];
        try {
            ServerSocket socket = bind(type, binding.getHost(), binding.getPort());
            return new TCP(socket, handler, poolFactory);
        } catch (IOException ioe) {
            throw new UncheckedIOException("Cannot listen on " + type + " "
                    + binding.getHost() + "@" + binding.getPort(), ioe);
        }
    }

    /** Takes an already-bound socket; use listen() to make one. */
    TCP(final ServerSocket serverSocket, final QueryHandler handler,
        final Supplier<ExecutorService> poolFactory) {
        this.serverSocket = serverSocket;
        this.handler = handler;
        this.poolFactory = poolFactory;
    }

    private static ServerSocket bind(final String type, final String address, final int port)
            throws IOException {
        final ServerSettings settings = JDNSS.settings();
        int backlog = settings.backlog();
        switch(type) {
            case "TLS":
                assert settings.keystoreFile() != null;
                assert settings.keystorePassword().value() != null;
                System.setProperty("javax.net.ssl.keyStore", settings.keystoreFile());
                System.setProperty("javax.net.ssl.keyStorePassword", settings.keystorePassword().value());
                if (settings.debugSSL()) {
                    System.setProperty("javax.net.debug", "all");
                }

                SSLServerSocketFactory sslServerSocketfactory =
                        (SSLServerSocketFactory)SSLServerSocketFactory.getDefault();
                return sslServerSocketfactory.createServerSocket(port, backlog, InetAddress.getByName(address));
            case "TCP":
                return new ServerSocket(port, backlog, InetAddress.getByName(address));
            default:
                throw new IOException("Unsupported TCP type: " + type);
        }
    }

    int localPort() {
        return serverSocket.getLocalPort();
    }

    /**
     * Stops the listener.  Closing the socket wakes a thread blocked in
     * accept(), which then throws and run() returns.
     */
    void shutdown() {
        try {
            serverSocket.close();
        } catch (IOException ioe) {
            logger.catching(ioe);
        }
    }

    ExecutorService createThreadPool() {
        return poolFactory.get();
    }

    private static ExecutorService fixedSizePool() {
        return Executors.newFixedThreadPool(JDNSS.settings().threads());
    }

    Future<?> submitSocketTask(final ExecutorService pool, final Socket socket) {
        return pool.submit(new TCPThread(socket, handler));
    }

    void waitForCompletion(final Future<?> future) {
        try {
            future.get();
        } catch (InterruptedException | ExecutionException e) {
            logger.catching(e);
        }
    }

    void exitProcess(final int statusCode) {
        System.exit(statusCode);
    }

    public void run() {
        logger.traceEntry();

        ExecutorService pool = createThreadPool();

        while (true) {
            Socket socket;

            try {
                socket = serverSocket.accept();
            } catch (IOException ioe) {
                if (serverSocket.isClosed()) {
                    logger.info("TCP listener stopped: socket closed");
                } else {
                    logger.catching(ioe);
                }
                // Let connections already being answered finish.
                pool.shutdown();
                return;
            }

            logger.trace("Received TCP packet");

            Future<?> f = submitSocketTask(pool, socket);

            // if we're only supposed to answer once, and we're the first,
            // bring everything down with us.
            if (JDNSS.settings().once()) {
                waitForCompletion(f);
                exitProcess(0);
            }
        }
    }
}
