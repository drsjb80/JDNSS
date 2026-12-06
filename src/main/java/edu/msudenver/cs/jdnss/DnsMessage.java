package edu.msudenver.cs.jdnss;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * An immutable, fully parsed DNS message (RFC 1035 section 4).
 *
 * Unlike Query and Header, which assume they are reading a client's query,
 * this parses any message, including replies from upstream servers.  Those
 * replies are untrusted, so every length and offset is checked and any
 * problem raises MalformedMessageException.
 *
 * Names inside RDATA are decompressed for the record types that are allowed
 * to use compression, so each WireRecord stands on its own and can be
 * copied into a new message safely.
 */
final class DnsMessage {
    private static final int HEADER_LENGTH = 12;
    private static final int QUESTION_FIXED_LENGTH = 4;   // type, class
    private static final int RECORD_FIXED_LENGTH = 10;    // type, class, ttl, rdlength
    private static final int SOA_COUNTERS_LENGTH = 20;    // serial .. minimum
    private static final long MAX_TTL = 0x7fffffffL;
    private static final int TYPE_OPT = 41;

    private static final int QR_BIT = 0x8000;
    private static final int OPCODE_SHIFT = 11;
    private static final int OPCODE_MASK = 0xf;
    private static final int AA_BIT = 0x0400;
    private static final int TC_BIT = 0x0200;
    private static final int RD_BIT = 0x0100;
    private static final int RA_BIT = 0x0080;
    private static final int AD_BIT = 0x0020;
    private static final int CD_BIT = 0x0010;
    private static final int RCODE_MASK = 0x000f;

    /**
     * The shape of RDATA for the record types whose RDATA contains names
     * that may be compressed: RFC 1035 types (RFC 3597 section 4) plus SRV,
     * which some servers compress even though RFC 2782 says not to.
     */
    private enum RdataShape {
        NAME,            // NS, CNAME, PTR, MD, MF, MB, MG, MR
        TWO_NAMES,       // MINFO
        SOA,             // two names then 20 bytes of counters
        PREFERENCE_NAME, // MX: 2-byte preference then a name
        SRV,             // 6 bytes (priority, weight, port) then a name
        NAME_THEN_DATA,  // NSEC: a name, compressed in mDNS (RFC 6762 section 6.1), then a bitmap
        OPAQUE;          // everything else: copied as-is

        static RdataShape forType(final int type) {
            switch (type) {
                case 2: case 3: case 4: case 5: case 7: case 8: case 9: case 12:
                    return NAME;
                case 14:
                    return TWO_NAMES;
                case 6:
                    return SOA;
                case 15:
                    return PREFERENCE_NAME;
                case 33:
                    return SRV;
                case 47:
                    return NAME_THEN_DATA;
                default:
                    return OPAQUE;
            }
        }
    }

    /** One entry from the question section. */
    record Question(byte[] name, int type, int qclass) {
        Question {
            name = name.clone();
        }

        @Override
        public byte[] name() {
            return name.clone();
        }

        byte[] toBytes() {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(name, 0, name.length);
            writeU16(out, type);
            writeU16(out, qclass);
            return out.toByteArray();
        }
    }

    /** One resource record, with every name stored uncompressed. */
    record WireRecord(byte[] name, int type, int rrclass, long ttl, byte[] rdata) {
        WireRecord {
            name = name.clone();
            rdata = rdata.clone();
        }

        @Override
        public byte[] name() {
            return name.clone();
        }

        @Override
        public byte[] rdata() {
            return rdata.clone();
        }

        /** This record with its TTL reduced by seconds, but not below zero. */
        WireRecord withTtlReducedBy(final long seconds) {
            return new WireRecord(name, type, rrclass, Math.max(0, ttl - seconds), rdata);
        }

        byte[] toBytes() {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(name, 0, name.length);
            writeU16(out, type);
            writeU16(out, rrclass);
            writeU16(out, (int) (ttl >> 16));
            writeU16(out, (int) ttl);
            writeU16(out, rdata.length);
            out.write(rdata, 0, rdata.length);
            return out.toByteArray();
        }
    }

    private final int id;
    private final int flags;
    private final List<Question> questions;
    private final List<WireRecord> answers;
    private final List<WireRecord> authorities;
    private final List<WireRecord> additionals;

    private DnsMessage(final int id, final int flags, final List<Question> questions,
                       final List<WireRecord> answers, final List<WireRecord> authorities,
                       final List<WireRecord> additionals) {
        this.id = id;
        this.flags = flags;
        this.questions = Collections.unmodifiableList(questions);
        this.answers = Collections.unmodifiableList(answers);
        this.authorities = Collections.unmodifiableList(authorities);
        this.additionals = Collections.unmodifiableList(additionals);
    }

    /**
     * A response we put together ourselves, such as the iterative
     * resolver's final answer, built from records it has already checked.
     * It has no ID or question: ResolverReply takes those from the client's
     * request.
     */
    static DnsMessage response(final int rcode, final List<WireRecord> answers,
                               final List<WireRecord> authorities) {
        return new DnsMessage(0, QR_BIT | (rcode & RCODE_MASK), new ArrayList<>(),
                new ArrayList<>(answers), new ArrayList<>(authorities), new ArrayList<>());
    }

    /**
     * A copy of this message as it should be served seconds after it was
     * received: every record's TTL reduced by that much, but not below
     * zero (RFC 1035 section 3.2.1).  The OPT record is left alone: its
     * "TTL" holds EDNS flags, not a time.
     */
    DnsMessage withTtlsReducedBy(final long seconds) {
        return new DnsMessage(id, flags, new ArrayList<>(questions),
                reduceTtls(answers, seconds), reduceTtls(authorities, seconds),
                reduceTtls(additionals, seconds));
    }

    private static List<WireRecord> reduceTtls(final List<WireRecord> records, final long seconds) {
        List<WireRecord> reduced = new ArrayList<>();
        for (WireRecord record : records) {
            if (TYPE_OPT == record.type()) {
                reduced.add(record);
            } else {
                reduced.add(record.withTtlReducedBy(seconds));
            }
        }
        return reduced;
    }

    /**
     * Parses a complete DNS message.  Bytes after the last record are
     * ignored, as some servers pad their replies.
     */
    static DnsMessage parse(final byte[] message) throws MalformedMessageException {
        if (message.length < HEADER_LENGTH) {
            throw new MalformedMessageException("message shorter than a DNS header");
        }

        int id = readU16(message, 0);
        int flags = readU16(message, 2);
        int questionCount = readU16(message, 4);
        int answerCount = readU16(message, 6);
        int authorityCount = readU16(message, 8);
        int additionalCount = readU16(message, 10);

        Cursor cursor = new Cursor(HEADER_LENGTH);
        List<Question> questions = new ArrayList<>();
        for (int i = 0; i < questionCount; i++) {
            questions.add(readQuestion(message, cursor));
        }

        List<WireRecord> answers = readRecords(message, cursor, answerCount);
        List<WireRecord> authorities = readRecords(message, cursor, authorityCount);
        List<WireRecord> additionals = readRecords(message, cursor, additionalCount);

        return new DnsMessage(id, flags, questions, answers, authorities, additionals);
    }

    /** Tracks the read position while parsing; never leaves this class. */
    private static final class Cursor {
        private int position;

        private Cursor(final int position) {
            this.position = position;
        }
    }

    private static Question readQuestion(final byte[] message, final Cursor cursor)
            throws MalformedMessageException {
        WireNames.NameRead name = WireNames.readName(message, cursor.position);
        int position = name.next();
        requireAvailable(message, position, QUESTION_FIXED_LENGTH, "question");

        int type = readU16(message, position);
        int qclass = readU16(message, position + 2);
        cursor.position = position + QUESTION_FIXED_LENGTH;
        return new Question(name.wire(), type, qclass);
    }

    private static List<WireRecord> readRecords(final byte[] message, final Cursor cursor,
                                                final int count)
            throws MalformedMessageException {
        List<WireRecord> records = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            records.add(readRecord(message, cursor));
        }
        return records;
    }

    private static WireRecord readRecord(final byte[] message, final Cursor cursor)
            throws MalformedMessageException {
        WireNames.NameRead name = WireNames.readName(message, cursor.position);
        int position = name.next();
        requireAvailable(message, position, RECORD_FIXED_LENGTH, "resource record");

        int type = readU16(message, position);
        int rrclass = readU16(message, position + 2);
        long ttl = readU32(message, position + 4);
        int rdlength = readU16(message, position + 8);
        int rdataStart = position + RECORD_FIXED_LENGTH;
        requireAvailable(message, rdataStart, rdlength, "RDATA");

        // RFC 2181 section 8: a TTL with the top bit set is treated as zero.
        // Not for OPT, whose "TTL" holds the extended RCODE, version and flags.
        if (ttl > MAX_TTL && type != TYPE_OPT) {
            ttl = 0;
        }

        byte[] rdata = readRdata(message, type, rdataStart, rdataStart + rdlength);
        cursor.position = rdataStart + rdlength;
        return new WireRecord(name.wire(), type, rrclass, ttl, rdata);
    }

    private static byte[] readRdata(final byte[] message, final int type, final int start,
                                    final int end) throws MalformedMessageException {
        RdataShape shape = RdataShape.forType(type);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int position = start;

        switch (shape) {
            case NAME:
                position = copyName(message, position, end, out);
                break;
            case TWO_NAMES:
                position = copyName(message, position, end, out);
                position = copyName(message, position, end, out);
                break;
            case SOA:
                position = copyName(message, position, end, out);
                position = copyName(message, position, end, out);
                position = copyFixed(message, position, end, SOA_COUNTERS_LENGTH, out);
                break;
            case PREFERENCE_NAME:
                position = copyFixed(message, position, end, 2, out);
                position = copyName(message, position, end, out);
                break;
            case SRV:
                position = copyFixed(message, position, end, 6, out);
                position = copyName(message, position, end, out);
                break;
            case NAME_THEN_DATA:
                position = copyName(message, position, end, out);
                position = copyFixed(message, position, end, end - position, out);
                break;
            default:
                position = copyFixed(message, position, end, end - start, out);
                break;
        }

        if (position != end) {
            throw new MalformedMessageException("RDATA length does not match its contents");
        }
        return out.toByteArray();
    }

    /** Copies a decompressed name; its uncompressed bytes must lie inside the RDATA. */
    private static int copyName(final byte[] message, final int position, final int end,
                                final ByteArrayOutputStream out)
            throws MalformedMessageException {
        if (position >= end) {
            throw new MalformedMessageException("name missing from RDATA");
        }
        WireNames.NameRead name = WireNames.readName(message, position);
        if (name.next() > end) {
            throw new MalformedMessageException("name runs past the end of RDATA");
        }
        byte[] wire = name.wire();
        out.write(wire, 0, wire.length);
        return name.next();
    }

    private static int copyFixed(final byte[] message, final int position, final int end,
                                 final int length, final ByteArrayOutputStream out)
            throws MalformedMessageException {
        if (position + length > end) {
            throw new MalformedMessageException("RDATA shorter than its record type requires");
        }
        out.write(message, position, length);
        return position + length;
    }

    private static void requireAvailable(final byte[] message, final int position,
                                         final int length, final String what)
            throws MalformedMessageException {
        if (position + length > message.length) {
            throw new MalformedMessageException(what + " runs past the end of the message");
        }
    }

    private static int readU16(final byte[] message, final int position) {
        return ((message[position] & 0xff) << 8) | (message[position + 1] & 0xff);
    }

    private static long readU32(final byte[] message, final int position) {
        return ((long) readU16(message, position) << 16) | readU16(message, position + 2);
    }

    static void writeU16(final ByteArrayOutputStream out, final int value) {
        out.write((value >> 8) & 0xff);
        out.write(value & 0xff);
    }

    int id() {
        return id;
    }

    int flags() {
        return flags;
    }

    boolean isResponse() {
        return (flags & QR_BIT) != 0;
    }

    int opcode() {
        return (flags >> OPCODE_SHIFT) & OPCODE_MASK;
    }

    boolean isAuthoritative() {
        return (flags & AA_BIT) != 0;
    }

    boolean isTruncated() {
        return (flags & TC_BIT) != 0;
    }

    boolean isRecursionDesired() {
        return (flags & RD_BIT) != 0;
    }

    boolean isRecursionAvailable() {
        return (flags & RA_BIT) != 0;
    }

    boolean isAuthenticatedData() {
        return (flags & AD_BIT) != 0;
    }

    boolean isCheckingDisabled() {
        return (flags & CD_BIT) != 0;
    }

    int rcode() {
        return flags & RCODE_MASK;
    }

    List<Question> questions() {
        return questions;
    }

    List<WireRecord> answers() {
        return answers;
    }

    List<WireRecord> authorities() {
        return authorities;
    }

    List<WireRecord> additionals() {
        return additionals;
    }
}
