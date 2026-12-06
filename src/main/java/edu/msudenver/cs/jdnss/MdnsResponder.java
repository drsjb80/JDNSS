package edu.msudenver.cs.jdnss;

import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

/**
 * The rules of Multicast DNS (RFC 6762) for answering queries, kept apart
 * from the network so each rule can be read, and tested, on its own.
 *
 * Given one packet and who sent it, handle() returns what to send back,
 * or null for "say nothing".  mDNS says nothing a lot: there are no error
 * replies, because every host on the link hears every query, and only the
 * one that owns a name should answer for it.
 *
 * How mDNS differs from the unicast DNS that JDNSS serves:
 * <ul>
 * <li>A query may ask several questions, and may list answers the asker
 *     already has ("known answers"), which we then leave out.</li>
 * <li>A reply has ID 0 and no question section, and normally goes to the
 *     whole link by multicast, so every cache on it is refreshed at once.</li>
 * <li>Records we alone own carry the "cache-flush" bit.</li>
 * </ul>
 *
 * Thread safe: nothing here changes after construction.
 */
final class MdnsResponder {
    /** The port mDNS uses; queries from any other port are "legacy unicast" (section 6.7). */
    static final int MDNS_PORT = 5353;

    private static final int HEADER_LENGTH = 12;
    private static final int TYPE_ANY = 255;
    private static final int CLASS_IN = 1;
    private static final int CLASS_ANY = 255;
    private static final int CLASS_MASK = 0x7fff;
    /** Section 5.4: the top bit of a question's class asks for a unicast reply ("QU"). */
    private static final int UNICAST_RESPONSE = 0x8000;
    /** Section 18: QR (a response) and AA (authoritative); opcode and rcode are 0. */
    private static final int RESPONSE_FLAGS = 0x8400;
    /** Section 6.7: the longest TTL given to a plain DNS client. */
    private static final long LEGACY_MAX_TTL = 10;

    /**
     * What to send, and where.
     *
     * @param message   the reply's bytes
     * @param multicast true to send it to the group, so everyone hears it
     * @param unicastTo when not multicast, the one host to send it to; else null
     */
    record Reply(byte[] message, boolean multicast, InetSocketAddress unicastTo) {
        Reply {
            message = message.clone();
        }

        @Override
        public byte[] message() {
            return message.clone();
        }
    }

    private final HostRecords ours;
    private final Predicate<InetAddress> onLink;

    /**
     * @param ours   the records we answer with
     * @param onLink true for an address on our local link (see section 11)
     */
    MdnsResponder(final HostRecords ours, final Predicate<InetAddress> onLink) {
        this.ours = ours;
        this.onLink = onLink;
    }

    /** @return what to send in reply to packet, or null to stay silent */
    Reply handle(final byte[] packet, final InetSocketAddress sender) {
        // Section 11: mDNS is for the local link only.  Answering anyone
        // else would let strangers on the Internet map, or flood, the link.
        if (!onLink.test(sender.getAddress())) {
            return null;
        }

        DnsMessage query = parseQuery(packet);
        if (query == null) {
            return null;
        }
        if (MDNS_PORT != sender.getPort()) {
            return legacyReply(query, sender);
        }

        List<DnsMessage.WireRecord> answers = answersFor(query);
        answers.removeIf(record -> askerAlreadyKnows(query, record));
        if (answers.isEmpty()) {
            return null;
        }

        byte[] reply = build(0, List.of(), answers, additionalsFor(answers));
        if (everyQuestionWantsUnicast(query)) {
            return new Reply(reply, false, sender);
        }
        return new Reply(reply, true, null);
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
     * As always in mDNS, a name we don't own gets no reply at all.
     */
    private Reply legacyReply(final DnsMessage query, final InetSocketAddress sender) {
        List<DnsMessage.WireRecord> answers = answersFor(query);
        if (answers.isEmpty()) {
            return null;
        }
        byte[] reply = build(query.id(), query.questions(), forLegacyClient(answers),
                forLegacyClient(additionalsFor(answers)));
        return new Reply(reply, false, sender);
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
     * @return the query, or null if it isn't one we should answer: it is
     *     malformed, is a response, or (sections 18.3 and 18.11) has an
     *     opcode or rcode other than zero
     */
    private static DnsMessage parseQuery(final byte[] packet) {
        DnsMessage query;
        try {
            query = DnsMessage.parse(packet);
        } catch (MalformedMessageException e) {
            return null;
        }
        if (query.isResponse() || 0 != query.opcode() || 0 != query.rcode()) {
            return null;
        }
        return query;
    }

    /** Our records that answer any of the questions, each listed once. */
    private List<DnsMessage.WireRecord> answersFor(final DnsMessage query) {
        List<DnsMessage.WireRecord> answers = new ArrayList<>();
        for (DnsMessage.Question question : query.questions()) {
            for (DnsMessage.WireRecord record : ours.all()) {
                if (answers(question, record) && !answers.contains(record)) {
                    answers.add(record);
                }
            }
        }
        return answers;
    }

    private static boolean answers(final DnsMessage.Question question,
                                   final DnsMessage.WireRecord record) {
        int qclass = question.qclass() & CLASS_MASK;
        boolean classMatches = CLASS_IN == qclass || CLASS_ANY == qclass;
        boolean typeMatches = TYPE_ANY == question.type() || record.type() == question.type();
        return classMatches && typeMatches
                && WireNames.equalsIgnoreCase(question.name(), record.name());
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
            boolean sameRecord = known.type() == ourRecord.type()
                    && (known.rrclass() & CLASS_MASK) == (ourRecord.rrclass() & CLASS_MASK)
                    && WireNames.equalsIgnoreCase(known.name(), ourRecord.name())
                    && Arrays.equals(known.rdata(), ourRecord.rdata());
            if (sameRecord && known.ttl() >= ourRecord.ttl() / 2) {
                return true;
            }
        }
        return false;
    }

    /**
     * Section 6.2: when we answer with an address, we add our other
     * addresses for the same name, since the asker will very likely want
     * them next.  Asked for A, it gets our AAAA too, without a second query.
     */
    private List<DnsMessage.WireRecord> additionalsFor(final List<DnsMessage.WireRecord> answers) {
        List<DnsMessage.WireRecord> additionals = new ArrayList<>();
        for (DnsMessage.WireRecord record : ours.all()) {
            if (!answers.contains(record) && namesAnAnswer(record, answers)) {
                additionals.add(record);
            }
        }
        return additionals;
    }

    private static boolean namesAnAnswer(final DnsMessage.WireRecord record,
                                         final List<DnsMessage.WireRecord> answers) {
        for (DnsMessage.WireRecord answer : answers) {
            if (WireNames.equalsIgnoreCase(record.name(), answer.name())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Section 5.4: an asker sets the QU bit when it wants the reply sent
     * straight back to it, as it does on first joining a network.  We
     * reply by unicast only if every question asked for that; otherwise
     * someone wants the reply multicast, and one multicast reaches all.
     */
    private static boolean everyQuestionWantsUnicast(final DnsMessage query) {
        for (DnsMessage.Question question : query.questions()) {
            if (0 == (question.qclass() & UNICAST_RESPONSE)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The reply's bytes (section 18): QR and AA set, then the questions,
     * answers and additionals.  An mDNS reply has ID 0 and no questions; a
     * legacy unicast reply repeats the query's.  Names are written in full
     * rather than compressed, which is allowed and keeps this simple.
     */
    private static byte[] build(final int id, final List<DnsMessage.Question> questions,
                                final List<DnsMessage.WireRecord> answers,
                                final List<DnsMessage.WireRecord> additionals) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(HEADER_LENGTH);
        DnsMessage.writeU16(out, id);
        DnsMessage.writeU16(out, RESPONSE_FLAGS);
        DnsMessage.writeU16(out, questions.size());
        DnsMessage.writeU16(out, answers.size());
        DnsMessage.writeU16(out, 0);                    // authority records
        DnsMessage.writeU16(out, additionals.size());
        for (DnsMessage.Question question : questions) {
            out.writeBytes(question.toBytes());
        }
        for (DnsMessage.WireRecord record : answers) {
            out.writeBytes(record.toBytes());
        }
        for (DnsMessage.WireRecord record : additionals) {
            out.writeBytes(record.toBytes());
        }
        return out.toByteArray();
    }
}
