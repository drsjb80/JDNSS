package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Logger;

import java.net.InetAddress;
import java.util.concurrent.Semaphore;

/**
 * Answers clients by asking a Resolver (a Forwarder or IterativeResolver) instead of
 * local zone files.
 *
 * The checks run cheapest first, so unwanted traffic is turned away before
 * it costs any upstream work:
 *  1. the client must be on the allow list (no open resolver);
 *  2. the request must be a well-formed standard query with one question;
 *  3. class IN only; no ANY or zone transfers (amplification and abuse);
 *  4. recursion must be desired: a query without it asks only for what
 *     is already cached, which would show anyone what our clients have
 *     been looking up ("cache snooping");
 *  5. a free slot under the concurrency limit, else SERVFAIL immediately.
 *
 * Thread safe: the fields are immutable or thread safe (Semaphore).
 */
final class RecursiveQueryHandler implements QueryHandler {
    private static final Logger logger = JDNSS.logger;

    private static final int CLASS_IN = 1;
    private static final int TYPE_IXFR = 251;
    private static final int TYPE_AXFR = 252;
    private static final int TYPE_ANY = 255;

    private static final int NOERROR = ErrorCodes.NOERROR.getCode();
    private static final int FORMERR = ErrorCodes.FORMERROR.getCode();
    private static final int SERVFAIL = ErrorCodes.SERVFAIL.getCode();
    private static final int NOTIMP = ErrorCodes.NOTIMPL.getCode();
    private static final int REFUSED = ErrorCodes.REFUSED.getCode();
    // An extended RCODE (RFC 6891): too big for the header, so ResolverReply
    // puts its upper bits in the OPT record.
    private static final int BADVERS = 16;

    private final ClientAllowList allowList;
    private final Resolver resolver;
    private final Semaphore inFlight;

    /**
     * @param maxConcurrent the most lookups allowed at once; more get SERVFAIL
     *                      rather than waiting, so a flood can't pile up
     */
    RecursiveQueryHandler(final ClientAllowList allowList, final Resolver resolver,
                          final int maxConcurrent) {
        if (maxConcurrent < 1) {
            throw new IllegalArgumentException("maxConcurrent must be at least 1");
        }
        this.allowList = allowList;
        this.resolver = resolver;
        this.inFlight = new Semaphore(maxConcurrent);
    }

    @Override
    public byte[] handle(final Query query, final InetAddress client, final boolean udp) {
        DnsMessage request;
        try {
            request = DnsMessage.parse(query.getBuffer());
        } catch (MalformedMessageException e) {
            logger.debug("Malformed query from {}: {}", client, e.getMessage());
            return ResolverReply.headerOnly(query.getBuffer(), FORMERR);
        }

        int problem = checkRequest(request, query, client);
        if (problem != NOERROR) {
            return ResolverReply.error(request, query, problem);
        }
        return resolveWithinLimit(request, query, udp);
    }

    /** @return NOERROR to go ahead, otherwise the rcode to answer with */
    private int checkRequest(final DnsMessage request, final Query query, final InetAddress client) {
        if (!allowList.allows(client)) {
            logger.debug("Refusing {}: not on the allow list", client);
            return REFUSED;
        }
        if (request.opcode() != 0) {
            return NOTIMP;
        }
        if (query.getHeader().getRcode() == FORMERR) {
            return FORMERR; // Query found a malformed EDNS option
        }
        if (query.getOptrr() != null && query.getOptrr().isBadVersion()) {
            return BADVERS; // we speak EDNS version 0 only
        }
        if (request.questions().size() != 1) {
            return FORMERR;
        }

        DnsMessage.Question question = request.questions().get(0);
        if (question.qclass() != CLASS_IN || isRefusedType(question.type())) {
            return REFUSED;
        }
        if (!request.isRecursionDesired()) {
            return REFUSED;
        }
        return NOERROR;
    }

    /**
     * ANY gives huge replies (a DDoS amplification favorite, see RFC 8482),
     * and zone transfers are not something a resolver should relay.
     */
    private static boolean isRefusedType(final int type) {
        return type == TYPE_ANY || type == TYPE_AXFR || type == TYPE_IXFR;
    }

    private byte[] resolveWithinLimit(final DnsMessage request, final Query query,
                                      final boolean udp) {
        if (!inFlight.tryAcquire()) {
            logger.info("Too many lookups in flight; answering SERVFAIL");
            return ResolverReply.error(request, query, SERVFAIL);
        }

        DnsMessage.Question question = request.questions().get(0);
        try {
            DnsMessage upstream = resolver.resolve(question, isDnssecOk(query),
                    request.isCheckingDisabled());
            return ResolverReply.answer(request, query, upstream, udp);
        } catch (UpstreamFailureException e) {
            logger.info("Lookup failed: {}", e.getMessage());
            return ResolverReply.error(request, query, SERVFAIL);
        } catch (RuntimeException e) {
            // A bug should cost one SERVFAIL, not a worker thread or a slot.
            logger.error("Unexpected error resolving {}", WireNames.toText(question.name()), e);
            return ResolverReply.error(request, query, SERVFAIL);
        } finally {
            inFlight.release();
        }
    }

    private static boolean isDnssecOk(final Query query) {
        return query.getOptrr() != null && query.getOptrr().isDNSSEC();
    }
}
