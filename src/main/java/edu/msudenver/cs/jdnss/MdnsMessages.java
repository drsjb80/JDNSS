package edu.msudenver.cs.jdnss;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds the messages an mDNS responder sends (RFC 6762 section 18).
 * Names are written in full rather than compressed, which is allowed and
 * keeps this simple.
 */
final class MdnsMessages {
    private static final int HEADER_LENGTH = 12;
    private static final int QUERY_FLAGS = 0;
    /** QR (a response) and AA (authoritative); opcode and rcode are 0. */
    private static final int RESPONSE_FLAGS = 0x8400;
    private static final int TYPE_ANY = 255;
    private static final int CLASS_MASK = 0x7fff;
    /** Section 5.4: the top bit of a question's class asks for a unicast reply ("QU"). */
    private static final int UNICAST_RESPONSE = 0x8000;

    private MdnsMessages() {
        throw new UnsupportedOperationException("Utility class");
    }

    /** A response: ID 0 and no questions for mDNS; a legacy unicast reply repeats the query's. */
    static byte[] response(final int id, final List<DnsMessage.Question> questions,
                           final List<DnsMessage.WireRecord> answers,
                           final List<DnsMessage.WireRecord> additionals) {
        return message(id, RESPONSE_FLAGS, questions, answers, List.of(), additionals);
    }

    /**
     * Section 8.1: "is anyone using these names?"  One question per name,
     * each asking for every type (ANY), with QU set so a defender can
     * answer at once (section 8.1).  The records we propose go in the
     * authority section, for simultaneous probe tiebreaking (section 8.2).
     * Section 8.1 also asks that all of a host's names be probed in one
     * message, so a host with a service probes its host name and its
     * service instance name together.
     */
    static byte[] probe(final List<byte[]> names, final List<DnsMessage.WireRecord> proposed) {
        int qclass = (proposed.get(0).rrclass() & CLASS_MASK) | UNICAST_RESPONSE;
        List<DnsMessage.Question> questions = new ArrayList<>();
        for (byte[] name : names) {
            questions.add(new DnsMessage.Question(name, TYPE_ANY, qclass));
        }

        // The cache-flush bit means something only in responses.
        List<DnsMessage.WireRecord> authorities = new ArrayList<>();
        for (DnsMessage.WireRecord record : proposed) {
            authorities.add(new DnsMessage.WireRecord(record.name(), record.type(),
                    record.rrclass() & CLASS_MASK, record.ttl(), record.rdata()));
        }
        return message(0, QUERY_FLAGS, questions, List.of(), authorities, List.of());
    }

    /** Section 8.3: an unsolicited response telling everyone our records. */
    static byte[] announcement(final List<DnsMessage.WireRecord> records) {
        return response(0, List.of(), records, List.of());
    }

    /** Section 10.1: our records with a TTL of zero, so caches drop them. */
    static byte[] goodbye(final List<DnsMessage.WireRecord> records) {
        List<DnsMessage.WireRecord> expired = new ArrayList<>();
        for (DnsMessage.WireRecord record : records) {
            expired.add(new DnsMessage.WireRecord(record.name(), record.type(), record.rrclass(),
                    0, record.rdata()));
        }
        return announcement(expired);
    }

    private static byte[] message(final int id, final int flags,
                                  final List<DnsMessage.Question> questions,
                                  final List<DnsMessage.WireRecord> answers,
                                  final List<DnsMessage.WireRecord> authorities,
                                  final List<DnsMessage.WireRecord> additionals) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(HEADER_LENGTH);
        DnsMessage.writeU16(out, id);
        DnsMessage.writeU16(out, flags);
        DnsMessage.writeU16(out, questions.size());
        DnsMessage.writeU16(out, answers.size());
        DnsMessage.writeU16(out, authorities.size());
        DnsMessage.writeU16(out, additionals.size());
        for (DnsMessage.Question question : questions) {
            out.writeBytes(question.toBytes());
        }
        writeRecords(out, answers);
        writeRecords(out, authorities);
        writeRecords(out, additionals);
        return out.toByteArray();
    }

    private static void writeRecords(final ByteArrayOutputStream out,
                                     final List<DnsMessage.WireRecord> records) {
        for (DnsMessage.WireRecord record : records) {
            out.writeBytes(record.toBytes());
        }
    }
}
