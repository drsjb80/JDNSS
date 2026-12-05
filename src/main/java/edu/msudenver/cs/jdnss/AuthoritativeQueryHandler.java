package edu.msudenver.cs.jdnss;

import java.net.InetAddress;

/**
 * Answers queries only from the zones this server is authoritative for.
 * This is the original JDNSS behavior.
 *
 * Stateless, so a single instance can safely be shared by all threads.
 */
class AuthoritativeQueryHandler implements QueryHandler {
    @Override
    public byte[] handle(final Query query, final InetAddress client, final boolean udp) {
        return new Response(query, udp).getBytes();
    }
}
