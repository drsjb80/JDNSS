package edu.msudenver.cs.jdnss;

/**
 * Finds the answer to one question on behalf of a client: a Forwarder
 * asks a configured upstream resolver, and an IterativeResolver walks down
 * from the root servers itself.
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
