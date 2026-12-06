package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * Receives packets until the link is closed, and hands each one to the
 * event thread to be handled there.
 *
 * Receiving waits on the network, so it has its own thread.  Handling
 * runs on the event thread, alongside the timers, so the host's state is
 * only ever touched by that one thread.
 */
final class MdnsServer implements Runnable {
    private static final Logger logger = JDNSS.logger;

    private final MdnsLink link;
    private final Executor events;
    private final Consumer<MdnsLink.Received> handler;

    MdnsServer(final MdnsLink link, final Executor events,
               final Consumer<MdnsLink.Received> handler) {
        this.link = link;
        this.events = events;
        this.handler = handler;
    }

    /** Receives packets until the link is closed. */
    @Override
    public void run() {
        while (true) {
            MdnsLink.Received received;
            try {
                received = link.receive();
            } catch (IOException e) {
                // One bad packet shouldn't stop us receiving the rest.
                logger.warn("Couldn't receive a packet: {}", e.getMessage());
                continue;
            }
            if (received == null) {
                return; // the link was closed
            }
            events.execute(() -> handler.accept(received));
        }
    }
}
