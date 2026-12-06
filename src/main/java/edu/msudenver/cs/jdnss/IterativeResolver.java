package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.LongSupplier;
import java.util.function.UnaryOperator;

/**
 * Finds answers the way RFC 1034 section 5.3.3 describes, with no
 * forwarder: ask a root server, follow its referral to the com servers,
 * follow theirs to example.com's servers, and so on until a server that
 * is authoritative for the name answers.
 *
 * Every reply comes from a server we don't control, so the rules for what
 * to believe matter more than anything else here.  The central idea is
 * "bailiwick": a server may only speak for names inside the zone it was
 * asked about.
 *
 *  - A referral must point strictly further down the tree, toward the
 *    name we want.  Referrals up or sideways are ignored (they could send
 *    us in circles or to an attacker's zone).
 *  - Glue (addresses for the name servers in a referral) is used only
 *    for servers whose names are inside the referring server's zone.
 *    Anything else is looked up properly, starting from the root.
 *  - From an answer we keep only records for the name we asked about.
 *    If it is a CNAME, records for the target are used only if the
 *    target is in the same zone; otherwise we look the target up from the
 *    root.
 *  - Only replies with the AA bit count as answers.
 *
 * And the work done for one client question is limited, so a malicious
 * zone can't make us flood other servers (the 2020 NXNSAttack used
 * referrals that listed many name servers with no glue).
 *
 * Referrals are remembered ("known zones"), so a later question about
 * www.example.com goes straight to example.com's servers instead of
 * starting at the root again.  Only referrals that passed the checks
 * above are kept, so a server can't plant a delegation outside its own
 * zone.  A delegation is kept for the shortest TTL among its NS records
 * and the glue it uses, and at most a day.  If a known zone's servers all
 * fail, the lookup starts again at the root, in case the zone has moved.
 *
 * Thread safety: the known zones are kept in a thread-safe TtlCache, the
 * other fields are immutable, and everything that changes during one
 * lookup lives in a Lookup object used by only one thread.
 */
final class IterativeResolver implements Resolver {
    private static final Logger logger = JDNSS.logger;

    /** Most queries sent for one client question (Unbound's limit since NXNSAttack). */
    static final int MAX_QUERIES = 32;
    /** Longest CNAME chain followed. */
    static final int MAX_CNAMES = 8;
    /** How deeply lookups of name-server addresses may nest. */
    static final int MAX_DEPTH = 4;

    private static final int TYPE_A = 1;
    private static final int TYPE_NS = 2;
    private static final int TYPE_CNAME = 5;
    private static final int TYPE_SOA = 6;
    private static final int TYPE_DS = 43;
    private static final int TYPE_RRSIG = 46;
    private static final int TYPE_NSEC = 47;
    private static final int TYPE_NSEC3 = 50;
    private static final int CLASS_IN = 1;
    private static final int RCODE_NOERROR = 0;
    private static final int RCODE_NXDOMAIN = 3;
    private static final int IPV4_LENGTH = 4;
    private static final int DNS_PORT = 53;

    private static final byte[] ROOT_ZONE = {0};

    /** The most zones whose servers are remembered at once. */
    static final int KNOWN_ZONES = 10_000;

    private final List<InetSocketAddress> rootServers;
    private final UpstreamQuery upstream;
    private final UnaryOperator<List<InetSocketAddress>> serverOrder;
    /** Accepted referrals, by zone name in lowercase text. */
    private final TtlCache<String, Delegation> knownZones;

    /** A resolver that starts from the real root servers. */
    IterativeResolver(final UpstreamTransport transport) {
        this(RootHints.SERVERS, new UpstreamQuery(transport), IterativeResolver::shuffled);
    }

    /**
     * @param serverOrder puts each list of servers in the order to try them;
     *                    random in real use, to spread the load
     */
    IterativeResolver(final List<InetSocketAddress> rootServers, final UpstreamQuery upstream,
                      final UnaryOperator<List<InetSocketAddress>> serverOrder) {
        this(rootServers, upstream, serverOrder, new TtlCache<>(KNOWN_ZONES));
    }

    /** For tests: a clock they can move by hand. */
    IterativeResolver(final List<InetSocketAddress> rootServers, final UpstreamQuery upstream,
                      final UnaryOperator<List<InetSocketAddress>> serverOrder,
                      final LongSupplier nowMillis) {
        this(rootServers, upstream, serverOrder, new TtlCache<>(KNOWN_ZONES, nowMillis));
    }

    private IterativeResolver(final List<InetSocketAddress> rootServers,
                              final UpstreamQuery upstream,
                              final UnaryOperator<List<InetSocketAddress>> serverOrder,
                              final TtlCache<String, Delegation> knownZones) {
        this.rootServers = List.copyOf(rootServers);
        this.upstream = upstream;
        this.serverOrder = serverOrder;
        this.knownZones = knownZones;
    }

    private static List<InetSocketAddress> shuffled(final List<InetSocketAddress> servers) {
        List<InetSocketAddress> copy = new ArrayList<>(servers);
        Collections.shuffle(copy, ThreadLocalRandom.current());
        return copy;
    }

    /**
     * @param checkingDisabled ignored: CD tells a validating resolver not to
     *                         validate, and authoritative servers don't
     *                         validate anyway.  (We don't validate yet either.)
     */
    @Override
    public DnsMessage resolve(final DnsMessage.Question question, final boolean dnssecOk,
                              final boolean checkingDisabled) throws UpstreamFailureException {
        return new Lookup(dnssecOk).resolve(question.name(), question.type(), 0);
    }

    /**
     * The servers for one zone, as a referral described them.  Shared
     * between threads once it is in knownZones, so nothing in it is ever
     * changed.
     *
     * @param zone             the zone they serve
     * @param addresses        addresses we may use (from the root hints or trusted glue)
     * @param namesWithoutGlue server names we would have to look up first
     * @param ttl              how long, in seconds, the referral's records may be kept
     */
    private record Delegation(byte[] zone, List<InetSocketAddress> addresses,
                              List<byte[]> namesWithoutGlue, long ttl) {
        Delegation {
            addresses = List.copyOf(addresses);
            namesWithoutGlue = List.copyOf(namesWithoutGlue);
        }
    }

    private static String zoneKey(final byte[] zone) {
        return WireNames.toText(zone).toLowerCase(Locale.ROOT);
    }

    /**
     * The deepest zone at or above name whose servers we know, or null.
     * The root isn't remembered: its servers come from the root hints.
     */
    private Delegation closestKnownZone(final byte[] name) {
        byte[] zone = name;
        while (zone != null && WireNames.labelCount(zone) > 0) {
            TtlCache.Hit<Delegation> hit = knownZones.get(zoneKey(zone));
            if (hit != null) {
                return hit.value();
            }
            zone = WireNames.parentOf(zone);
        }
        return null;
    }

    private void remember(final Delegation delegation) {
        knownZones.put(zoneKey(delegation.zone()), delegation,
                Math.min(delegation.ttl(), CachingResolver.MAX_TTL));
    }

    /**
     * What one server told us: either a final reply from a server
     * authoritative for {@code zone}, or a referral further down.
     */
    private record Step(DnsMessage reply, byte[] zone, Delegation referral) {
        static Step answer(final DnsMessage reply, final byte[] zone) {
            return new Step(reply, zone, null);
        }

        static Step referral(final Delegation referral) {
            return new Step(null, null, referral);
        }
    }

    /**
     * One client question's worth of work.  Not thread safe, and doesn't
     * need to be: it is created, used and dropped by a single thread.
     */
    private final class Lookup {
        private final boolean dnssecOk;
        private int queriesLeft = MAX_QUERIES;
        private int cnamesFollowed = 0;

        private Lookup(final boolean dnssecOk) {
            this.dnssecOk = dnssecOk;
        }

        /**
         * Resolves name/type, following CNAMEs, and returns a response
         * holding only records we have checked.
         *
         * @param depth how many name-server address lookups we are inside
         */
        DnsMessage resolve(final byte[] name, final int type, final int depth)
                throws UpstreamFailureException {
            List<DnsMessage.WireRecord> answers = new ArrayList<>();
            byte[] current = name;

            while (true) {
                Step step = walkDown(current, type, depth);
                DnsMessage reply = step.reply();

                if (reply.rcode() == RCODE_NXDOMAIN) {
                    return DnsMessage.response(RCODE_NXDOMAIN, answers,
                            negativeProof(reply, current, step.zone()));
                }

                // Read the answer section, following a CNAME chain while its
                // targets stay inside the zone this server is authoritative for.
                while (true) {
                    List<DnsMessage.WireRecord> found = recordsAt(reply, current, type);
                    if (!found.isEmpty()) {
                        answers.addAll(found);
                        return DnsMessage.response(RCODE_NOERROR, answers, List.of());
                    }

                    DnsMessage.WireRecord cname = cnameAt(reply, current);
                    if (cname == null) {
                        // The name exists but has no records of this type.
                        return DnsMessage.response(RCODE_NOERROR, answers,
                                negativeProof(reply, current, step.zone()));
                    }

                    answers.addAll(recordsAt(reply, current, TYPE_CNAME));
                    current = cname.rdata();
                    cnamesFollowed++;
                    if (cnamesFollowed > MAX_CNAMES) {
                        throw new UpstreamFailureException("CNAME chain too long at "
                                + WireNames.toText(name));
                    }
                    if (!WireNames.isAtOrBelow(current, step.zone())) {
                        break; // another zone's name: look it up from the root
                    }
                }
            }
        }

        /**
         * Follows referrals down to a server that answers, starting from the
         * deepest zone above the name whose servers we know, or else the root.
         */
        private Step walkDown(final byte[] name, final int type, final int depth)
                throws UpstreamFailureException {
            // DS records are held by the parent zone, not the child, so a DS
            // question must start above the name.
            byte[] searchFrom = TYPE_DS == type ? WireNames.parentOf(name) : name;
            Delegation known = searchFrom == null ? null : closestKnownZone(searchFrom);
            if (known != null) {
                try {
                    return walkFrom(known, name, type, depth);
                } catch (UpstreamFailureException e) {
                    if (queriesLeft == 0) {
                        throw e;
                    }
                    // The zone may have moved to new servers: ask from the top.
                    logger.debug("Known servers for {} failed ({}); starting again at the root",
                            WireNames.toText(known.zone()), e.getMessage());
                }
            }
            return walkFrom(new Delegation(ROOT_ZONE, rootServers, List.of(), 0), name, type, depth);
        }

        private Step walkFrom(final Delegation start, final byte[] name, final int type,
                              final int depth) throws UpstreamFailureException {
            Delegation servers = start;
            while (true) {
                Step step = askServersFor(servers, name, type, depth);
                if (step.referral() == null) {
                    return step;
                }
                servers = step.referral();
                remember(servers);
                logger.debug("Referred to {} for {}", WireNames.toText(servers.zone()),
                        WireNames.toText(name));
            }
        }

        /**
         * Tries the zone's servers one at a time until one gives an answer
         * or a referral.  Servers with addresses come first; servers we
         * would have to look up come last.
         */
        private Step askServersFor(final Delegation servers, final byte[] name, final int type,
                                   final int depth) throws UpstreamFailureException {
            for (InetSocketAddress server : serverOrder.apply(servers.addresses())) {
                Step step = askOneServer(server, servers.zone(), name, type);
                if (step != null) {
                    return step;
                }
            }

            for (byte[] serverName : servers.namesWithoutGlue()) {
                for (InetSocketAddress server : addressesOf(serverName, depth + 1)) {
                    Step step = askOneServer(server, servers.zone(), name, type);
                    if (step != null) {
                        return step;
                    }
                }
            }

            throw new UpstreamFailureException("no server for " + WireNames.toText(servers.zone())
                    + " answered " + WireNames.toText(name));
        }

        /** @return the server's answer or referral, or null to try another server */
        private Step askOneServer(final InetSocketAddress server, final byte[] zone,
                                  final byte[] name, final int type)
                throws UpstreamFailureException {
            if (queriesLeft == 0) {
                throw new UpstreamFailureException("query limit reached resolving "
                        + WireNames.toText(name));
            }
            queriesLeft--;

            DnsMessage reply;
            try {
                reply = upstream.ask(server, new DnsMessage.Question(name, type, CLASS_IN),
                        false, dnssecOk, false);
            } catch (IOException | MalformedMessageException e) {
                logger.debug("No usable reply from {}: {}", server, e.getMessage());
                return null;
            }

            if (isAuthoritativeAnswer(reply)) {
                return Step.answer(reply, zone);
            }
            Delegation referral = referralFrom(reply, name, zone);
            if (referral != null) {
                return Step.referral(referral);
            }

            logger.debug("{} gave neither an answer nor a usable referral for {}",
                    server, WireNames.toText(name));
            return null;
        }

        /**
         * Looks up a name server's IPv4 addresses, from the root, sharing
         * this lookup's query budget (once it runs out, every attempt fails
         * at once without sending anything).  An empty list means we couldn't.
         */
        private List<InetSocketAddress> addressesOf(final byte[] serverName, final int depth) {
            List<InetSocketAddress> addresses = new ArrayList<>();
            if (depth > MAX_DEPTH) {
                return addresses;
            }

            try {
                for (DnsMessage.WireRecord record : resolve(serverName, TYPE_A, depth).answers()) {
                    InetSocketAddress address = ipv4Address(record);
                    if (address != null) {
                        addresses.add(address);
                    }
                }
            } catch (UpstreamFailureException e) {
                logger.debug("Could not find name server {}: {}",
                        WireNames.toText(serverName), e.getMessage());
            }
            return addresses;
        }

        /** The records for name with this type, plus their signatures if the client wants them. */
        private List<DnsMessage.WireRecord> recordsAt(final DnsMessage reply, final byte[] name,
                                                      final int type) {
            List<DnsMessage.WireRecord> found = new ArrayList<>();
            boolean hasType = false;
            for (DnsMessage.WireRecord record : reply.answers()) {
                if (!isInternetRecordFor(record, name)) {
                    continue;
                }
                if (record.type() == type) {
                    found.add(record);
                    hasType = true;
                } else if (dnssecOk && record.type() == TYPE_RRSIG) {
                    found.add(record);
                }
            }
            return hasType ? found : List.of();
        }

        /**
         * The authority-section records that explain a negative answer: the
         * zone's SOA, and with DNSSEC the NSEC/NSEC3 records and signatures.
         * Only records inside the server's zone are kept.
         */
        private List<DnsMessage.WireRecord> negativeProof(final DnsMessage reply,
                                                          final byte[] name, final byte[] zone) {
            List<DnsMessage.WireRecord> kept = new ArrayList<>();
            for (DnsMessage.WireRecord record : reply.authorities()) {
                if (record.rrclass() != CLASS_IN || !WireNames.isAtOrBelow(record.name(), zone)) {
                    continue;
                }
                boolean isSoa = record.type() == TYPE_SOA && WireNames.isAtOrBelow(name, record.name());
                boolean isProof = dnssecOk && (record.type() == TYPE_NSEC
                        || record.type() == TYPE_NSEC3 || record.type() == TYPE_RRSIG);
                if (isSoa || isProof) {
                    kept.add(record);
                }
            }
            return kept;
        }
    }

    /**
     * An answer, NODATA or NXDOMAIN from a server that says it is
     * authoritative.  Without AA, a reply with records is a lame or lying
     * server, and the caller tries another.
     */
    private static boolean isAuthoritativeAnswer(final DnsMessage reply) {
        boolean finalRcode = reply.rcode() == RCODE_NOERROR || reply.rcode() == RCODE_NXDOMAIN;
        return finalRcode && reply.isAuthoritative();
    }

    /**
     * The referral in a reply, or null if there is no usable one.  See the
     * class comment for the bailiwick rules applied here.
     *
     * @param zone the zone the replying server was asked about
     */
    private static Delegation referralFrom(final DnsMessage reply, final byte[] name,
                                           final byte[] zone) {
        if (reply.rcode() != RCODE_NOERROR || !reply.answers().isEmpty()) {
            return null;
        }

        byte[] child = null;
        List<byte[]> serverNames = new ArrayList<>();
        long ttl = Long.MAX_VALUE; // the shortest TTL of the records used
        for (DnsMessage.WireRecord record : reply.authorities()) {
            if (record.type() != TYPE_NS || record.rrclass() != CLASS_IN) {
                continue;
            }
            if (child == null) {
                child = record.name();
            }
            if (WireNames.equalsIgnoreCase(record.name(), child)) {
                serverNames.add(record.rdata()); // NS RDATA is the server's name
                ttl = Math.min(ttl, record.ttl());
            }
        }

        if (child == null || !isStepDown(child, name, zone)) {
            return null;
        }

        List<InetSocketAddress> addresses = new ArrayList<>();
        List<byte[]> namesWithoutGlue = new ArrayList<>();
        for (byte[] serverName : serverNames) {
            List<DnsMessage.WireRecord> glue = trustedGlue(reply, serverName, zone);
            if (glue.isEmpty()) {
                namesWithoutGlue.add(serverName);
            }
            for (DnsMessage.WireRecord record : glue) {
                addresses.add(ipv4Address(record));
                ttl = Math.min(ttl, record.ttl());
            }
        }
        return new Delegation(child, addresses, namesWithoutGlue, ttl);
    }

    /**
     * True if the name is inside child, and child is deeper than zone.
     *
     * That is enough to make child a subzone of zone: we only ask a
     * zone's servers about names inside that zone, so zone and child are
     * both ancestors of the name, and the deeper of two ancestors is inside
     * the other.  Requiring "deeper" also guarantees the walk ends, since a
     * name has only so many labels.
     */
    private static boolean isStepDown(final byte[] child, final byte[] name, final byte[] zone) {
        return WireNames.isAtOrBelow(name, child)
                && WireNames.labelCount(child) > WireNames.labelCount(zone);
    }

    /**
     * The A records for serverName from the additional section, but only if
     * serverName is inside the zone of the server that sent them: com's
     * servers may tell us where ns.example.com is, not where ns.example.net is.
     */
    private static List<DnsMessage.WireRecord> trustedGlue(final DnsMessage reply,
                                                           final byte[] serverName,
                                                           final byte[] zone) {
        List<DnsMessage.WireRecord> glue = new ArrayList<>();
        if (!WireNames.isAtOrBelow(serverName, zone)) {
            return glue;
        }
        for (DnsMessage.WireRecord record : reply.additionals()) {
            if (isInternetRecordFor(record, serverName) && ipv4Address(record) != null) {
                glue.add(record);
            }
        }
        return glue;
    }

    private static DnsMessage.WireRecord cnameAt(final DnsMessage reply, final byte[] name) {
        for (DnsMessage.WireRecord record : reply.answers()) {
            if (record.type() == TYPE_CNAME && isInternetRecordFor(record, name)) {
                return record;
            }
        }
        return null;
    }

    private static boolean isInternetRecordFor(final DnsMessage.WireRecord record,
                                               final byte[] name) {
        return record.rrclass() == CLASS_IN && WireNames.equalsIgnoreCase(record.name(), name);
    }

    /** The address in an A record, or null for any other record. */
    private static InetSocketAddress ipv4Address(final DnsMessage.WireRecord record) {
        byte[] rdata = record.rdata();
        if (record.type() != TYPE_A || rdata.length != IPV4_LENGTH) {
            return null;
        }
        try {
            return new InetSocketAddress(InetAddress.getByAddress(rdata), DNS_PORT);
        } catch (UnknownHostException e) {
            return null; // not reachable: getByAddress only fails for bad lengths
        }
    }
}
