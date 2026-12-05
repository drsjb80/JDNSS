package edu.msudenver.cs.jdnss;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.function.Predicate;

/**
 * Sends one query to one upstream server and returns its reply.
 * An interface so the resolver logic can be tested without a network.
 */
interface UpstreamTransport {
    /**
     * Sends {@code query} over UDP and returns the first reply that
     * {@code isExpectedReply} accepts.  Other replies are ignored, so forged
     * packets can't make a lookup fail early.
     *
     * @throws java.net.SocketTimeoutException if no acceptable reply arrives in time
     */
    byte[] exchangeUdp(byte[] query, InetSocketAddress server,
                       Predicate<byte[]> isExpectedReply) throws IOException;

    /** Sends {@code query} over TCP (used when a UDP reply was truncated). */
    byte[] exchangeTcp(byte[] query, InetSocketAddress server) throws IOException;
}
