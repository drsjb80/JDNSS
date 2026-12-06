package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Logger;

import java.io.IOException;

/**
 * Receives each packet, asks the MdnsResponder what to say, and says it.
 *
 * One thread does it all, one packet at a time.  Answering takes
 * microseconds and mDNS traffic is light, so more threads would add
 * locking and buy nothing.
 */
final class MdnsServer implements Runnable {
    private static final Logger logger = JDNSS.logger;

    private final MdnsLink link;
    private final MdnsResponder responder;

    MdnsServer(final MdnsLink link, final MdnsResponder responder) {
        this.link = link;
        this.responder = responder;
    }

    /** Answers packets until the link is closed. */
    @Override
    public void run() {
        while (true) {
            MdnsLink.Received received;
            try {
                received = link.receive();
            } catch (IOException e) {
                // One bad packet shouldn't stop us answering the rest.
                logger.warn("Couldn't receive a packet: {}", e.getMessage());
                continue;
            }
            if (received == null) {
                return; // the link was closed
            }
            answer(received);
        }
    }

    private void answer(final MdnsLink.Received received) {
        MdnsResponder.Reply reply = responder.handle(received.packet(), received.sender());
        if (reply == null) {
            return;
        }
        try {
            if (reply.multicast()) {
                link.sendMulticast(reply.message());
            } else {
                link.sendUnicast(reply.message(), reply.unicastTo());
            }
        } catch (IOException e) {
            logger.warn("Couldn't send a reply: {}", e.getMessage());
        }
    }
}
