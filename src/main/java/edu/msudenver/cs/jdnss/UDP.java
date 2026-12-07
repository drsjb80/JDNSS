package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;

/**
 * Listens for DNS queries over UDP and answers each one on a pool thread.
 */
class UDP extends Thread
{
    final DatagramSocket dsocket;
    final Logger logger = JDNSS.logger;
    private final QueryHandler handler;
    private final Supplier<ExecutorService> poolFactory;

    /**
     * Binds the socket now, on the caller's thread, so a port that is
     * taken or privileged stops startup with a clear message.  Binding
     * here rather than in a constructor means no half-made UDP is left
     * behind when it fails.
     */
    static UDP listen(final String[] parts) {
        return listen(parts, new AuthoritativeQueryHandler(), UDP::fixedSizePool);
    }

    /**
     * @param poolFactory makes the executor that runs one task per query;
     *                    the resolver uses virtual threads
     */
    static UDP listen(final String[] parts, final QueryHandler handler,
                      final Supplier<ExecutorService> poolFactory) {
        NetworkBinding binding = NetworkBinding.fromParts(parts);
        try {
            DatagramSocket socket = new DatagramSocket(binding.getPort(),
                    InetAddress.getByName(binding.getHost()));
            return new UDP(socket, handler, poolFactory);
        } catch (IOException ioe) {
            // Fail at startup with a clear message.  Logging and carrying on
            // left a listener with no socket, which died on its first receive
            // while the rest of the server ran as if all were well.
            throw new UncheckedIOException("Cannot listen on UDP "
                    + binding.getHost() + "@" + binding.getPort(), ioe);
        }
    }

    /** Takes an already-bound socket; use listen() to make one. */
    UDP(final DatagramSocket socket, final QueryHandler handler,
        final Supplier<ExecutorService> poolFactory) {
        this.dsocket = socket;
        this.handler = handler;
        this.poolFactory = poolFactory;
    }

    /**
     * Stops the listener.  Closing the socket is the standard way to wake a
     * thread blocked in receive(): the receive throws, run() sees the socket
     * is closed, and returns.
     */
    void shutdown() {
        dsocket.close();
    }

    /**
     * The receive buffer's size.  Our OPT record tells clients they may
     * send us this much, so a smaller buffer would cut their queries off.
     */
    int packetSize() {
        return OPTRR.OUR_UDP_PAYLOAD;
    }

    ExecutorService createThreadPool() {
        return poolFactory.get();
    }

    private static ExecutorService fixedSizePool() {
        int threadPoolSize = JDNSS.settings().threads();
        return Executors.newFixedThreadPool(threadPoolSize);
    }

    void receivePacket(final DatagramPacket packet) throws IOException {
        dsocket.receive(packet);
    }

    Future<?> submitPacketTask(final ExecutorService pool, final DatagramPacket packet) {
        return pool.submit(
                new UDPThread(
                        Utils.trimByteArray(packet.getData(), packet.getLength()),
                        dsocket, packet.getPort(), packet.getAddress(), handler
                )
        );
    }

    /**
     * Blocks until the task finishes.  get() waits without polling, unlike
     * the earlier sleep loop.  An interrupt stops the wait and is passed
     * on by restoring the thread's interrupt flag rather than discarding it.
     */
    void waitForCompletion(final Future<?> future) {
        try {
            future.get();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException ee) {
            logger.catching(ee);
        }
    }

    void exitProcess(final int statusCode) {
        System.exit(statusCode);
    }

    public void run()
    {
        logger.traceEntry();

        int size = packetSize();

        byte[] buffer = new byte[size];
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        ExecutorService pool = createThreadPool();

        while (true)
        {
            try
            {
                receivePacket(packet);
            }
            catch (IOException ioe)
            {
                // A closed socket fails every receive at once, so retrying
                // would spin forever.  Stop instead, letting queries already
                // in progress finish.
                if (dsocket.isClosed()) {
                    logger.info("UDP listener stopped: socket closed");
                    pool.shutdown();
                    return;
                }
                logger.catching(ioe);
                continue;
            }

            Future<?> f = submitPacketTask(pool, packet);

            // if we're only supposed to answer once, and we're the first,
            // bring everything down with us.
            if (JDNSS.settings().once()) {
                waitForCompletion(f);
                /*
                try 
                {   
                    f.get();
                }
                catch (InterruptedException | ExecutionException ie)
                {   
                    logger.catching(ie);
                }
                */

                exitProcess(0);
            }
        }
    }
}
