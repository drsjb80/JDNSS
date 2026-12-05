package edu.msudenver.cs.jdnss;

/**
 * Finds the answer to one question on behalf of a client.  Phase 1 has a
 * Forwarder (ask a configured upstream resolver); a later iterative
 * resolver (walk down from the root servers) will implement this too.
 *
 * Implementations are called from many threads at once and must be thread safe.
 */
interface Resolver {
    /**
     * @param dnssecOk         the client asked for DNSSEC records (EDNS DO bit)
     * @param checkingDisabled the client set CD and will validate itself
     * @return a response whose rcode is NOERROR or NXDOMAIN
     * @throws UpstreamFailureException if no usable answer could be found
     */
    DnsMessage resolve(DnsMessage.Question question, boolean dnssecOk, boolean checkingDisabled)
            throws UpstreamFailureException;
}
