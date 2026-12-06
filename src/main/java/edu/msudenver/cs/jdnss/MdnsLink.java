package edu.msudenver.cs.jdnss;

import java.io.IOException;
import java.net.InetSocketAddress;

/**
 * Where an mDNS responder's packets come from and go to.  The real one is
 * a multicast socket (MulticastMdnsLink); tests use a fake, so the server
 * loop can be tested without a network.
 */
interface MdnsLink {
    /** One packet, and who sent it. */
    record Received(byte[] packet, InetSocketAddress sender) {
        public Received {
            packet = packet.clone();
        }

        @Override
        public byte[] packet() {
            return packet.clone();
        }
    }

    /**
     * Waits for the next packet.
     *
     * @return the packet, or null once the link has been closed
     * @throws IOException if this one packet couldn't be received
     */
    Received receive() throws IOException;

    /** Sends to every mDNS host on the link (224.0.0.251, port 5353). */
    void sendMulticast(byte[] message) throws IOException;

    /** Sends to one host only. */
    void sendUnicast(byte[] message, InetSocketAddress to) throws IOException;
}
