package edu.msudenver.cs.jdnss;

import java.net.InetAddress;

/**
 * Turns a parsed client query into the bytes of a DNS response.
 *
 * The transports (UDP, TCP/TLS, HTTPS) only move bytes; deciding what the
 * answer is belongs to a QueryHandler.  This keeps the authoritative server
 * and the recursive resolver as separate roles that share the same
 * transport code.
 *
 * Implementations are shared by many worker threads at once, so they must
 * be thread safe.
 */
interface QueryHandler {
    /**
     * @param query  the already-parsed client query
     * @param client the address the query came from (for access control)
     * @param udp    true when the response must respect UDP size limits
     * @return the complete DNS response message
     */
    byte[] handle(Query query, InetAddress client, boolean udp);
}
