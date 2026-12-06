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
    DatagramSocket dsocket;
    final Logger logger = JDNSS.logger;
    private final QueryHandler handler;
    private final Supplier<ExecutorService> poolFactory;

    UDP() { // for tests, which supply their own socket
        this.handler = new AuthoritativeQueryHandler();
        this.poolFactory = UDP::fixedSizePool;
    }

    public UDP(String[] parts) {
        this(parts, new AuthoritativeQueryHandler());
    }

    UDP(String[] parts, QueryHandler handler) {
        this(parts, handler, UDP::fixedSizePool);
    }

    /**
     * @param poolFactory makes the executor that runs one task per query;
     *                    the resolver uses virtual threads
     */
    UDP(String[] parts, QueryHandler handler, Supplier<ExecutorService> poolFactory) {
        this.handler = handler;
        this.poolFactory = poolFactory;
        NetworkBinding binding = NetworkBinding.fromParts(parts);
        try {
            dsocket = new DatagramSocket(binding.getPort(), InetAddress.getByName(binding.getHost()));
        } catch (IOException ioe) {
            // Fail at startup with a clear message.  Logging and carrying on
            // left a listener with no socket, which died on its first receive
            // while the rest of the server ran as if all were well.
            throw new UncheckedIOException("Cannot listen on UDP "
                    + binding.getHost() + "@" + binding.getPort(), ioe);
        }
    }

    /**
     * Stops the listener.  Closing the socket is the standard way to wake a
     * thread blocked in receive(): the receive throws, run() sees the socket
     * is closed, and returns.
     */
    void shutdown() {
        dsocket.close();
    }

    int packetSize() {
        return 512;
    }

    ExecutorService createThreadPool() {
        return poolFactory.get();
    }

    private static ExecutorService fixedSizePool() {
        int threadPoolSize = JDNSS.jargs.getThreads();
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

    /**
     * This method is used by both UDP and MC
     */
    public void run()
    {
        logger.traceEntry();

        /*
        "Multicast DNS Messages carried by UDP may be up to the IP MTU of the
        physical interface, less the space required for the IP header(20
        bytes for IPv4; 40 bytes for IPv6) and the UDP header(8 bytes)."

        Ergo, we should probably calculate those values here instead of
        just going with 1500.
        */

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
            if (JDNSS.jargs.isOnce()) {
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
