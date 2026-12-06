package edu.msudenver.cs.jdnss;

import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;

/**
 * Remembers answers, so a question asked again is answered without going
 * upstream.  It wraps another Resolver, a Forwarder or an
 * IterativeResolver, and is itself a Resolver.
 *
 * What is kept, and for how long:
 * <ul>
 * <li>an answer: until its shortest-lived record expires, and at most a day;</li>
 * <li>"no such name" (NXDOMAIN) or "no such data": for the smaller of the
 *     SOA record's TTL and its MINIMUM field (RFC 2308 section 5), and at
 *     most three hours.  Without an SOA there is no TTL to use, so it isn't
 *     kept;</li>
 * <li>a failure: never, so a server that recovers is asked again at once.</li>
 * </ul>
 * A cached answer is served with each TTL reduced by the time it has spent
 * in the cache.
 *
 * Each answer is kept whole and used only for the question it answered.
 * Records that came along as extra information, such as name server
 * addresses in the additional section, are never used to answer some other
 * question: trusting them that way is how caches get poisoned.
 *
 * Thread safe: the TtlCache is, and nothing else here changes.  Two clients
 * asking the same new question at the same moment may both go upstream;
 * the second answer simply replaces the first.
 */
final class CachingResolver implements Resolver {
    /** The longest any answer is kept, like Unbound's default cache-max-ttl. */
    static final long MAX_TTL = 86_400;
    /** The longest a negative answer is kept; RFC 2308 section 5 suggests one to three hours. */
    static final long MAX_NEGATIVE_TTL = 3 * 3_600;

    private static final int TYPE_SOA = 6;
    private static final int TYPE_OPT = 41;
    private static final int NOERROR = 0;
    private static final int NXDOMAIN = 3;
    private static final int SOA_MINIMUM_LENGTH = 4; // the last field of an SOA's data

    /**
     * What makes two questions the same.  The name is lowercased, since
     * DNS names are case-insensitive (RFC 4343).  DO and CD are included
     * because they change what the answer holds: with DO it carries
     * DNSSEC signatures.
     */
    private record Key(String name, int type, int qclass, boolean dnssecOk,
                       boolean checkingDisabled) {
    }

    private final Resolver upstream;
    private final TtlCache<Key, DnsMessage> cache;

    /** @param maxEntries the most answers kept at once */
    CachingResolver(final Resolver upstream, final int maxEntries) {
        this(upstream, new TtlCache<>(maxEntries));
    }

    /** For tests: a clock they can move by hand. */
    CachingResolver(final Resolver upstream, final int maxEntries, final LongSupplier nowMillis) {
        this(upstream, new TtlCache<>(maxEntries, nowMillis));
    }

    private CachingResolver(final Resolver upstream, final TtlCache<Key, DnsMessage> cache) {
        this.upstream = upstream;
        this.cache = cache;
    }

    /** The resolver asked when the answer isn't cached. */
    Resolver upstream() {
        return upstream;
    }

    @Override
    public DnsMessage resolve(final DnsMessage.Question question, final boolean dnssecOk,
                              final boolean checkingDisabled) throws UpstreamFailureException {
        Key key = new Key(WireNames.toText(question.name()).toLowerCase(Locale.ROOT),
                question.type(), question.qclass(), dnssecOk, checkingDisabled);

        TtlCache.Hit<DnsMessage> hit = cache.get(key);
        if (hit != null) {
            return hit.value().withTtlsReducedBy(hit.ageSeconds());
        }

        // A failure throws, so it never reaches the cache.
        DnsMessage answer = upstream.resolve(question, dnssecOk, checkingDisabled);
        cache.put(key, answer, howLongToKeep(answer));
        return answer;
    }

    /** In seconds; zero means don't keep it. */
    static long howLongToKeep(final DnsMessage answer) {
        if (NOERROR != answer.rcode() && NXDOMAIN != answer.rcode()) {
            return 0;
        }

        // No record may be served after its own TTL has run out.
        long shortest = Math.min(shortestTtl(answer.answers()),
                Math.min(shortestTtl(answer.authorities()), shortestTtl(answer.additionals())));

        DnsMessage.WireRecord soa = soaIn(answer.authorities());
        boolean negative = NXDOMAIN == answer.rcode() || answer.answers().isEmpty() || soa != null;
        if (!negative) {
            return Math.min(shortest, MAX_TTL);
        }
        if (soa == null) {
            return 0;
        }
        return Math.min(Math.min(shortest, soaMinimum(soa)), MAX_NEGATIVE_TTL);
    }

    private static long shortestTtl(final List<DnsMessage.WireRecord> records) {
        long shortest = Long.MAX_VALUE;
        for (DnsMessage.WireRecord record : records) {
            // An OPT record's "TTL" holds EDNS flags, not a time.
            if (TYPE_OPT != record.type()) {
                shortest = Math.min(shortest, record.ttl());
            }
        }
        return shortest;
    }

    private static DnsMessage.WireRecord soaIn(final List<DnsMessage.WireRecord> records) {
        for (DnsMessage.WireRecord record : records) {
            if (TYPE_SOA == record.type()) {
                return record;
            }
        }
        return null;
    }

    /** The SOA's MINIMUM field, its last four bytes: the TTL for negative answers. */
    private static long soaMinimum(final DnsMessage.WireRecord soa) {
        byte[] rdata = soa.rdata();
        if (rdata.length < SOA_MINIMUM_LENGTH) {
            return 0; // malformed: don't cache
        }
        long minimum = 0;
        for (int i = rdata.length - SOA_MINIMUM_LENGTH; i < rdata.length; i++) {
            minimum = (minimum << 8) | (rdata[i] & 0xff);
        }
        return minimum;
    }
}
