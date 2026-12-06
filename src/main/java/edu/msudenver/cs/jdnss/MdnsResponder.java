package edu.msudenver.cs.jdnss;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * What to answer, by the rules of Multicast DNS (RFC 6762).  This class
 * only decides which records answer a query; when and how they are sent
 * is MdnsOutbox's job, and which queries get here at all is MdnsHost's.
 *
 * How mDNS answers differ from the unicast DNS that JDNSS serves:
 * <ul>
 * <li>A query may ask several questions, and may list answers the asker
 *     already has ("known answers"), which we then leave out.</li>
 * <li>A reply has ID 0 and no question section, and normally goes to the
 *     whole link by multicast, so every cache on it is refreshed at once.</li>
 * <li>Records we alone own carry the "cache-flush" bit.</li>
 * <li>There are no error replies.  A name that isn't ours gets silence;
 *     a type our name doesn't have gets an NSEC record saying so.</li>
 * </ul>
 *
 * Thread safe: nothing here changes after construction.
 */
final class MdnsResponder {
    /** The port mDNS uses; queries from any other port are "legacy unicast" (section 6.7). */
    static final int MDNS_PORT = 5353;

    private static final int TYPE_A = 1;
    private static final int TYPE_PTR = 12;
    private static final int TYPE_AAAA = 28;
    private static final int TYPE_SRV = 33;
    private static final int TYPE_ANY = 255;
    private static final int CLASS_IN = 1;
    private static final int CLASS_ANY = 255;
    private static final int CLASS_MASK = 0x7fff;
    /** Section 5.4: the top bit of a question's class asks for a unicast reply ("QU"). */
    private static final int UNICAST_RESPONSE = 0x8000;
    /** Section 6.7: the longest TTL given to a plain DNS client. */
    private static final long LEGACY_MAX_TTL = 10;

    /** How soon an answer should go out (sections 6, 6.3 and 7.2). */
    enum Timing {
        /** Defending our name against another host's probe: at once (section 8.1). */
        DEFEND,
        /** One question, all of whose answers are ours alone: at once (section 6). */
        NOW,
        /** Several questions: other hosts may answer some, so wait 20-120 ms (section 6.3). */
        SHORT_DELAY,
        /** More known answers are coming (TC set): wait 400-500 ms (section 7.2). */
        LONG_DELAY
    }

    /**
     * What to answer a query with.
     *
     * @param answers          the records that answer it
     * @param additionals      records the asker will probably want next
     * @param timing           how soon to send it
     * @param unicastRequested every question had the QU bit set
     * @param asker            who asked
     */
    record Answer(List<DnsMessage.WireRecord> answers, List<DnsMessage.WireRecord> additionals,
                  Timing timing, boolean unicastRequested, InetSocketAddress asker) {
        Answer {
            answers = List.copyOf(answers);
            additionals = List.copyOf(additionals);
        }
    }

    private final MdnsRecords ours;

    /** @param ours the records we answer with */
    MdnsResponder(final MdnsRecords ours) {
        this.ours = ours;
    }

    /**
     * @param query a query from port 5353 with at least one question
     * @return our answer, or null if we have nothing to say
     */
    Answer answer(final DnsMessage query, final InetSocketAddress asker) {
        List<DnsMessage.WireRecord> answers = answersFor(query);
        answers.removeIf(record -> askerAlreadyKnows(query, record));
        if (answers.isEmpty()) {
            return null;
        }
        return new Answer(answers, additionalsFor(answers), timingFor(query, answers),
                everyQuestionWantsUnicast(query), asker);
    }

    /**
     * Section 6.7, "legacy unicast": a query from a port other than 5353
     * comes from a plain DNS client, such as dig, that knows nothing of
     * mDNS.  It gets an ordinary DNS reply, sent straight back to it:
     * <ul>
     * <li>with its ID and question repeated, so it can match the reply to
     *     its query;</li>
     * <li>with TTLs of at most 10 seconds, because its cache won't hear
     *     the multicasts that would tell it when our records change;</li>
     * <li>without the cache-flush bit (section 10.2), which it would take
     *     to be part of the class.</li>
     * </ul>
     *
     * @return the reply's bytes, or null for a name we don't own
     */
    byte[] legacyReply(final DnsMessage query) {
        List<DnsMessage.WireRecord> answers = answersFor(query);
        if (answers.isEmpty()) {
            return null;
        }
        return MdnsMessages.response(query.id(), query.questions(), forLegacyClient(answers),
                forLegacyClient(additionalsFor(answers)));
    }

    private static List<DnsMessage.WireRecord> forLegacyClient(
            final List<DnsMessage.WireRecord> records) {
        List<DnsMessage.WireRecord> changed = new ArrayList<>();
        for (DnsMessage.WireRecord record : records) {
            changed.add(new DnsMessage.WireRecord(record.name(), record.type(),
                    record.rrclass() & CLASS_MASK, Math.min(record.ttl(), LEGACY_MAX_TTL),
                    record.rdata()));
        }
        return changed;
    }

    /**
     * Our records that answer any of the questions, each listed once.  A
     * question about one of our unique names, for a type it doesn't have,
     * is answered with that name's NSEC record (section 6.1): we own the
     * name outright, having probed for it, so there is no such record
     * anywhere.  A shared name, such as "_http._tcp.local", gets no NSEC:
     * another host may well have the record we lack.
     */
    private List<DnsMessage.WireRecord> answersFor(final DnsMessage query) {
        List<DnsMessage.WireRecord> answers = new ArrayList<>();
        for (DnsMessage.Question question : query.questions()) {
            if (!isInternetClass(question)) {
                continue;
            }
            List<DnsMessage.WireRecord> named = ours.named(question.name());
            if (named.isEmpty()) {
                continue;
            }
            boolean answered = false;
            for (DnsMessage.WireRecord record : named) {
                if (TYPE_ANY == question.type() || record.type() == question.type()) {
                    addOnce(answers, record);
                    answered = true;
                }
            }
            DnsMessage.WireRecord nsec = ours.nsecFor(question.name());
            if (!answered && nsec != null) {
                addOnce(answers, nsec);
            }
        }
        return answers;
    }

    private static boolean isInternetClass(final DnsMessage.Question question) {
        int qclass = question.qclass() & CLASS_MASK;
        return CLASS_IN == qclass || CLASS_ANY == qclass;
    }

    /**
     * Adds a record unless an identical one is there already.  NSEC records
     * are built afresh each time, so compare contents, not objects.
     */
    private static void addOnce(final List<DnsMessage.WireRecord> records,
                                final DnsMessage.WireRecord record) {
        if (!containsSame(records, record)) {
            records.add(record);
        }
    }

    private static boolean containsSame(final List<DnsMessage.WireRecord> records,
                                        final DnsMessage.WireRecord record) {
        for (DnsMessage.WireRecord listed : records) {
            if (isSameRecord(listed, record)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Section 7.1, known-answer suppression: the asker listed records it
     * already has in the answer section of its query.  We leave one out if
     * it is listed there with at least half its TTL left; with less, the
     * asker's copy needs refreshing, so we send it anyway.
     */
    private static boolean askerAlreadyKnows(final DnsMessage query,
                                             final DnsMessage.WireRecord ourRecord) {
        for (DnsMessage.WireRecord known : query.answers()) {
            if (isSameRecord(known, ourRecord) && known.ttl() >= ourRecord.ttl() / 2) {
                return true;
            }
        }
        return false;
    }

    /** Same name, type, class (without the cache-flush bit) and data; the TTL may differ. */
    static boolean isSameRecord(final DnsMessage.WireRecord a, final DnsMessage.WireRecord b) {
        return a.type() == b.type()
                && (a.rrclass() & CLASS_MASK) == (b.rrclass() & CLASS_MASK)
                && WireNames.equalsIgnoreCase(a.name(), b.name())
                && Arrays.equals(a.rdata(), b.rdata());
    }

    /**
     * Records the asker will very likely want next, so it needn't ask again.
     * <ul>
     * <li>RFC 6763 section 12.1: a browse pointer (PTR) leads to a service
     *     instance, so add the instance's SRV and TXT records, and the
     *     addresses the SRV record names.</li>
     * <li>RFC 6763 section 12.2: an SRV record names a host, so add its
     *     addresses.</li>
     * <li>RFC 6762 section 6.2: an address answer gets our other addresses
     *     too; asked for A, the asker gets AAAA without a second query.</li>
     * </ul>
     * Whenever addresses are added and we have none of one family, our
     * host name's NSEC record says so.
     */
    private List<DnsMessage.WireRecord> additionalsFor(final List<DnsMessage.WireRecord> answers) {
        boolean wantsService = false;
        boolean wantsAddresses = false;
        for (DnsMessage.WireRecord answer : answers) {
            int type = answer.type();
            if (TYPE_PTR == type && ours.isInstanceName(answer.rdata())) {
                wantsService = true;
                wantsAddresses = true;
            } else if (TYPE_SRV == type || TYPE_A == type || TYPE_AAAA == type) {
                wantsAddresses = true;
            }
        }

        List<DnsMessage.WireRecord> candidates = new ArrayList<>();
        if (wantsService) {
            candidates.add(ours.srv());
            candidates.add(ours.txt());
        }
        if (wantsAddresses) {
            candidates.addAll(ours.addresses());
            if (!ours.hasAddressType(TYPE_A) || !ours.hasAddressType(TYPE_AAAA)) {
                candidates.add(ours.nsecFor(ours.hostName()));
            }
        }

        List<DnsMessage.WireRecord> additionals = new ArrayList<>();
        for (DnsMessage.WireRecord candidate : candidates) {
            if (!containsSame(answers, candidate)) {
                addOnce(additionals, candidate);
            }
        }
        return additionals;
    }

    /**
     * Section 6: an answer made only of records we alone own goes out at
     * once.  If a shared record is among them, other hosts may answer the
     * same question, so we wait 20-120 ms to let their replies and ours be
     * merged by the askers' caches instead of colliding (sections 6 and 6.3).
     */
    private Timing timingFor(final DnsMessage query, final List<DnsMessage.WireRecord> answers) {
        if (isProbeForOurName(query)) {
            return Timing.DEFEND;
        }
        if (query.isTruncated()) {
            return Timing.LONG_DELAY;
        }
        if (query.questions().size() > 1 || anyShared(answers)) {
            return Timing.SHORT_DELAY;
        }
        return Timing.NOW;
    }

    private boolean anyShared(final List<DnsMessage.WireRecord> answers) {
        for (DnsMessage.WireRecord answer : answers) {
            if (ours.isShared(answer)) {
                return true;
            }
        }
        return false;
    }

    /** Section 8.2: a probe proposes records for the name in its authority section. */
    private boolean isProbeForOurName(final DnsMessage query) {
        for (DnsMessage.WireRecord proposed : query.authorities()) {
            for (byte[] name : ours.uniqueNames()) {
                if (WireNames.equalsIgnoreCase(proposed.name(), name)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Section 5.4: an asker sets the QU bit when it would accept a reply
     * sent straight back to it, as it does on first joining a network.
     * Only if every question asked for that; otherwise someone wants the
     * reply multicast, and one multicast reaches all.
     */
    private static boolean everyQuestionWantsUnicast(final DnsMessage query) {
        for (DnsMessage.Question question : query.questions()) {
            if (0 == (question.qclass() & UNICAST_RESPONSE)) {
                return false;
            }
        }
        return true;
    }
}
