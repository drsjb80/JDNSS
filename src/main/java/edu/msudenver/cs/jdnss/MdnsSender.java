package edu.msudenver.cs.jdnss;

import java.io.IOException;
import java.net.InetSocketAddress;

/**
 * Where an mDNS responder's packets go.  MdnsHost and MdnsOutbox only ever
 * send, so this is all they are given: one socket (MulticastMdnsLink), or
 * both an IPv4 and an IPv6 one (DualStackSender).
 */
interface MdnsSender {
    /** Sends to every mDNS host on the link: to 224.0.0.251 or FF02::FB, port 5353. */
    void sendMulticast(byte[] message) throws IOException;

    /** Sends to one host only. */
    void sendUnicast(byte[] message, InetSocketAddress to) throws IOException;
}
