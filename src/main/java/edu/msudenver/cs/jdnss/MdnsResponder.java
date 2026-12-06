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
    private static final int TYPE_AAAA = 28;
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

    private final HostRecords ours;

    /** @param ours the records we answer with */
    MdnsResponder(final HostRecords ours) {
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
        return new Answer(answers, additionalsFor(answers), timingFor(query),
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
     * question about our name, for a type it doesn't have, is answered
     * with our NSEC record (section 6.1): we own the name outright, having
     * probed for every type, so we know there is no such record anywhere.
     */
    private List<DnsMessage.WireRecord> answersFor(final DnsMessage query) {
        List<DnsMessage.WireRecord> answers = new ArrayList<>();
        for (DnsMessage.Question question : query.questions()) {
            if (!isAboutOurName(question)) {
                continue;
            }
            boolean answered = false;
            for (DnsMessage.WireRecord record : ours.all()) {
                if (TYPE_ANY == question.type() || record.type() == question.type()) {
                    addOnce(answers, record);
                    answered = true;
                }
            }
            if (!answered) {
                addOnce(answers, ours.nsec());
            }
        }
        return answers;
    }

    private boolean isAboutOurName(final DnsMessage.Question question) {
        int qclass = question.qclass() & CLASS_MASK;
        return (CLASS_IN == qclass || CLASS_ANY == qclass)
                && WireNames.equalsIgnoreCase(question.name(), ours.name());
    }

    /** The records come from HostRecords, so each is the same object every time. */
    private static void addOnce(final List<DnsMessage.WireRecord> records,
                                final DnsMessage.WireRecord record) {
        if (!records.contains(record)) {
            records.add(record);
        }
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
     * Section 6.2: when we answer with an address, we add our other
     * addresses, since the asker will very likely want them next.  Asked
     * for A, it gets our AAAA too, without a second query.  If we have no
     * addresses of the other kind, our NSEC record says so.
     */
    private List<DnsMessage.WireRecord> additionalsFor(final List<DnsMessage.WireRecord> answers) {
        List<DnsMessage.WireRecord> additionals = new ArrayList<>();
        boolean answeredWithAnAddress = false;
        for (DnsMessage.WireRecord answer : answers) {
            if (TYPE_A == answer.type() || TYPE_AAAA == answer.type()) {
                answeredWithAnAddress = true;
            }
        }
        if (!answeredWithAnAddress) {
            return additionals;
        }

        for (DnsMessage.WireRecord record : ours.all()) {
            if (!answers.contains(record)) {
                additionals.add(record);
            }
        }
        boolean missingAFamily = !ours.hasType(TYPE_A) || !ours.hasType(TYPE_AAAA);
        if (missingAFamily && !answers.contains(ours.nsec())) {
            additionals.add(ours.nsec());
        }
        return additionals;
    }

    private Timing timingFor(final DnsMessage query) {
        if (isProbeForOurName(query)) {
            return Timing.DEFEND;
        }
        if (query.isTruncated()) {
            return Timing.LONG_DELAY;
        }
        if (query.questions().size() > 1) {
            return Timing.SHORT_DELAY;
        }
        return Timing.NOW;
    }

    /** Section 8.2: a probe proposes records for the name in its authority section. */
    private boolean isProbeForOurName(final DnsMessage query) {
        for (DnsMessage.WireRecord proposed : query.authorities()) {
            if (WireNames.equalsIgnoreCase(proposed.name(), ours.name())) {
                return true;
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
