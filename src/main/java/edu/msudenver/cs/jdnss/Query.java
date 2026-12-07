package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Logger;

import java.io.UnsupportedEncodingException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * One question: a name, a type and a class.
 *
 * @param typeCode the type number as sent, kept even when it is not
 *                 recognized (see type())
 * @param unicastResponse mDNS's "QU" bit, the top bit of the class
 */
record Question(String name, int typeCode, int qclass, boolean unicastResponse) {
    Question(final String name, final RRCode type, final int qclass,
             final boolean unicastResponse) {
        this(name, type.getCode(), qclass, unicastResponse);
    }

    /**
     * The question's type, or null if JDNSS does not recognize it.  Clients
     * may ask for any type, including ones newer than this server (such as
     * HTTPS, 65): an unrecognized type is kept as a number rather than
     * rejected, so the query still gets an answer (RFC 3597).
     */
    RRCode type() {
        for (RRCode rrCode : RRCode.values()) {
            if (rrCode.hasCode() && rrCode.getCode() == typeCode) {
                return rrCode;
            }
        }
        return null;
    }

    boolean isKnownType() {
        return type() != null;
    }
}

/**
 * A request, read whole by parse(): its header, its questions and its OPT
 * record.  Problems the reply must report (FORMERR, NOTIMP) are in the
 * header's RCODE; an EDNS version we don't speak is in the OPT record.
 *
 * @param buffer the request as it arrived
 * @param optrr the request's OPT record, with our server cookie if it sent
 *              a cookie; null if it had none
 */
record Query(Header header, byte[] buffer, List<Question> questions, OPTRR optrr) {
    private static final Logger logger = JDNSS.logger;

    private static final int UNICAST_RESPONSE_MASK = 0xc000;
    private static final int OPT_TYPE_CODE = 41;
    private static final int OPCODE_QUERY = 0;

    /**
     * Reads a request.  Nothing is asserted: this is data from the network.
     *
     * @param clientIPaddress who sent it, which a server cookie is made from
     * @throws NotAQueryException if the packet is not a query at all: too
     *         short to hold a header, or a response (QR set)
     */
    static Query parse(final byte[] buffer, final String clientIPaddress) {
        logger.traceEntry();
        if (buffer.length < Header.LENGTH) {
            throw new NotAQueryException("packet shorter than a DNS header");
        }
        final Header header = Header.parse(buffer);
        if (header.response()) {
            throw new NotAQueryException("packet is a response, not a query");
        }

        // DnsMessage checks every length and offset, so after this the
        // names and records below can be read without running off the end.
        final DnsMessage message;
        try {
            message = DnsMessage.parse(buffer);
        } catch (MalformedMessageException e) {
            logger.debug("Malformed request: {}", e.getMessage());
            return rejected(header, buffer, List.of(), null, ErrorCodes.FORMERROR);
        }

        /*
        The question section is used to carry the "question" in most queries,
        i.e., the parameters that deinfo what is being asked.  The section
        contains QDCOUNT(usually 1) entries, each of the following format:

        1  1  1  1  1  1
        0  1  2  3  4  5  6  7  8  9  0  1  2  3  4  5
        +--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
        |                                               |
        /                     QNAME                     /
        /                                               /
        +--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
        |                     QTYPE                     |
        +--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
        |                     QCLASS                    |
        +--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
        */
        final List<Question> questions = readQuestions(buffer, header.numQuestions());

        // Only standard queries are supported; NOTIFY, UPDATE and the
        // rest get NOTIMP, with their question echoed.
        if (header.opcode() != OPCODE_QUERY) {
            return rejected(header, buffer, questions, null, ErrorCodes.NOTIMPL);
        }

        // A query carries no answer or authority records.
        if (!message.answers().isEmpty() || !message.authorities().isEmpty()) {
            return rejected(header, buffer, questions, null, ErrorCodes.FORMERROR);
        }

        // RFC 9619: and no more than one question.  A reply has one RCODE
        // and one AA bit, so it can't answer two, and it must not carry
        // more than one question, so none are echoed.
        if (questions.size() > 1) {
            return rejected(header, buffer, List.of(), null, ErrorCodes.FORMERROR);
        }

        return withOptRecord(header, buffer, questions, message.additionals(), clientIPaddress);
    }

    /** A request the reply only reports an error for. */
    private static Query rejected(final Header header, final byte[] buffer,
                                  final List<Question> questions, final OPTRR optrr,
                                  final ErrorCodes error) {
        return new Query(header.withRcode(error), buffer, questions, optrr);
    }

    private static List<Question> readQuestions(final byte[] buffer, final int count) {
        final List<Question> questions = new ArrayList<>();
        int location = Header.LENGTH;
        for (int i = 0; i < count; i++) {
            final Map.Entry<String, Integer> nameAndEnd = DnsNameCodec.parseName(location, buffer);
            location = nameAndEnd.getValue();
            final int qtype = Utils.addThem(buffer[location++], buffer[location++]);
            final int qclass = Utils.addThem(buffer[location++], buffer[location++]);
            final boolean unicastResponse =
                    (qclass & UNICAST_RESPONSE_MASK) == UNICAST_RESPONSE_MASK;
            questions.add(new Question(nameAndEnd.getKey(), qtype, qclass, unicastResponse));
        }
        return List.copyOf(questions);
    }

    /**
     * Finds the OPT record (EDNS, RFC 6891) among the additional records,
     * and finishes the query with it.  Other additional records, such as a
     * TSIG signature, are ignored: we can't check them, so we answer as if
     * they weren't there.
     */
    private static Query withOptRecord(final Header header, final byte[] buffer,
                                       final List<Question> questions,
                                       final List<DnsMessage.WireRecord> additionals,
                                       final String clientIPaddress) {
        logger.traceEntry();

        OPTRR optrr = null;
        for (DnsMessage.WireRecord record : additionals) {
            if (record.type() != OPT_TYPE_CODE) {
                continue;
            }

            // When an OPT RR is included within any DNS message, it
            // MUST be the only OPT RR in that message.  Its owner is
            // always the root, the one-byte name 0.
            if (optrr != null || record.name().length != 1) {
                return rejected(header, buffer, questions, optrr, ErrorCodes.FORMERROR);
            }

            try {
                optrr = OPTRR.parse(record.toBytes());
            } catch (IllegalArgumentException e) {
                logger.debug("Malformed OPT record: {}", e.getMessage());
                return rejected(header, buffer, questions, null, ErrorCodes.FORMERROR);
            }

            if (optrr.hasFormErr()) {
                return rejected(header, buffer, questions, optrr, ErrorCodes.FORMERROR);
            }
            if (optrr.hasCookie()) {
                optrr = withOurCookie(optrr, clientIPaddress);
            }
        }

        /* For servers with DNS Cookies enabled, the QUERY opcode behavior is
        extended to support queries with an empty Question Section (a QDCOUNT
            of zero (0)), provided that an OPT record is present with a COOKIE
        option.  Such servers will send a reply that has an empty
        Answer Section and has a COOKIE option containing the Client Cookie
        and a valid Server Cookie. (RFC 7873 section 5.4) */
        if (questions.isEmpty() && (optrr == null || !optrr.hasCookie())) {
            return rejected(header, buffer, questions, optrr, ErrorCodes.FORMERROR);
        }
        return new Query(header, buffer, questions, optrr);
    }

    private static OPTRR withOurCookie(final OPTRR optrr, final String clientIPaddress) {
        try {
            return optrr.withServerCookie(clientIPaddress);
        } catch (UnsupportedEncodingException e) {
            logger.error(e);
            return optrr;
        }
    }

    byte[] buildResponseQueries() {
        byte[] bytes = new byte[0];
        for (Question question : questions) {
            bytes = Utils.combine(bytes, DnsNameCodec.convertString(question.name()));
            bytes = Utils.combine(bytes, Utils.getTwoBytes(question.typeCode(), 2));
            bytes = Utils.combine(bytes, Utils.getTwoBytes(question.qclass(), 2));
        }
        return bytes;
    }
}
