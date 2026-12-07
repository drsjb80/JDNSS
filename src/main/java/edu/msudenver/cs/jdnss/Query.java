package edu.msudenver.cs.jdnss;

import lombok.Getter;
import lombok.ToString;
import org.apache.logging.log4j.Logger;

import java.io.UnsupportedEncodingException;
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

@ToString
// final: the constructor rejects packets that aren't queries by throwing, and a
// subclass could otherwise capture a half-built instance (SpotBugs CT_CONSTRUCTOR_THROW).
final class Query {
    private final Logger logger = JDNSS.logger;

    private static final int DNS_HEADER_LENGTH = 12;
    private static final int UNICAST_RESPONSE_MASK = 0xc000;
    private static final int OPT_TYPE_CODE = 41;
    private static final int OPCODE_QUERY = 0;

    // Problems found while parsing make a new header with their RCODE.
    @Getter private Header header;
    @Getter private final byte[] buffer;
    @Getter private Question[] queries = new Question[0];
    @Getter private OPTRR optrr;

    /**
     * creates a Query from a packet
     *
     * @throws IllegalArgumentException if the packet is not a query at all:
     *         too short to hold a header, or a response (QR set).  These
     *         get no reply; answering a response could start an endless
     *         exchange between two servers.
     */
    Query(byte buffer[]) {
        if (buffer.length < DNS_HEADER_LENGTH) {
            throw new IllegalArgumentException("packet shorter than a DNS header");
        }
        this.buffer = buffer;
        this.header = Header.parse(buffer);
        if (header.response()) {
            throw new IllegalArgumentException("packet is a response, not a query");
        }
    }

    /**
     * Evaluates and saves all questions
     */
    void parseQueries(String clientIPaddress) {
        logger.traceEntry();

        // Problems found here are recorded in the header's RCODE (FORMERR,
        // NOTIMP) or the OPT record (BADVERS) for the reply to report.
        // Nothing is asserted: this is data from the network.

        // DnsMessage checks every length and offset, so after this the
        // names and records below can be read without running off the end.
        DnsMessage message;
        try {
            message = DnsMessage.parse(buffer);
        } catch (MalformedMessageException e) {
            logger.debug("Malformed request: {}", e.getMessage());
            header = header.withRcode(ErrorCodes.FORMERROR);
            return;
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

        int location = DNS_HEADER_LENGTH;
        queries = new Question[header.numQuestions()];

        for (int i = 0; i < header.numQuestions(); i++) {
            location = parseQuestion(location, i);
        }

        /* For servers with DNS Cookies enabled, the QUERY opcode behavior is
        extended to support queries with an empty Question Section (a QDCOUNT
            of zero (0)), provided that an OPT record is present with a COOKIE
        option.  Such servers will send a reply that has an empty
        Answer Section and has a COOKIE option containing the Client Cookie
        and a valid Server Cookie. */

         /*
        At a server where DNS Cookies are not implemented and enabled, the
        presence of a COOKIE option is ignored and the server responds as if
        no COOKIE option had been included in the request.
        */

        // Only standard queries are supported; NOTIFY, UPDATE and the
        // rest get NOTIMP, with their question echoed.
        if (header.opcode() != OPCODE_QUERY) {
            header = header.withRcode(ErrorCodes.NOTIMPL);
            return;
        }

        // A query carries no answer or authority records.
        if (!message.answers().isEmpty() || !message.authorities().isEmpty()) {
            header = header.withRcode(ErrorCodes.FORMERROR);
            return;
        }

        // RFC 9619: and no more than one question.  A reply has one RCODE
        // and one AA bit, so it can't answer two, and it must not carry
        // more than one question, so none are echoed.
        if (header.numQuestions() > 1) {
            queries = new Question[0];
            header = header.withRcode(ErrorCodes.FORMERROR);
            return;
        }

        parseAdditionalRecords(message.additionals(), clientIPaddress);

        // No question at all is a format error, except for a query that
        // only asks for a server cookie (RFC 7873 section 5.4, above).
        // A malformed cookie has already been marked FORMERR.
        if (header.numQuestions() == 0 && !isCookieOnly()) {
            header = header.withRcode(ErrorCodes.FORMERROR);
        }
    }

    private boolean isCookieOnly() {
        return optrr != null && optrr.hasCookie();
    }

    private int parseQuestion(final int location, final int questionIndex) {
        int currentLocation = location;
        Map.Entry<String, Integer> StringAndNumber = DnsNameCodec.parseName(currentLocation, buffer);

        currentLocation = StringAndNumber.getValue();
        int qtype = Utils.addThem(buffer[currentLocation++], buffer[currentLocation++]);
        int qclass = Utils.addThem(buffer[currentLocation++], buffer[currentLocation++]);
        boolean QU = (qclass & UNICAST_RESPONSE_MASK) == UNICAST_RESPONSE_MASK;

        queries[questionIndex] = new Question(StringAndNumber.getKey(), qtype, qclass, QU);

        return currentLocation;
    }

    /**
     * Finds the OPT record (EDNS, RFC 6891) among the additional records.
     * Other additional records, such as a TSIG signature, are ignored: we
     * can't check them, so we answer as if they weren't there.
     */
    private void parseAdditionalRecords(final List<DnsMessage.WireRecord> additionals,
                                        final String clientIPaddress) {
        logger.traceEntry();

        for (DnsMessage.WireRecord record : additionals) {
            if (record.type() != OPT_TYPE_CODE) {
                continue;
            }

            // When an OPT RR is included within any DNS message, it
            // MUST be the only OPT RR in that message.  Its owner is
            // always the root, the one-byte name 0.
            if (optrr != null || record.name().length != 1) {
                header = header.withRcode(ErrorCodes.FORMERROR);
                return;
            }

            try {
                this.optrr = OPTRR.parse(record.toBytes());
            } catch (IllegalArgumentException e) {
                logger.debug("Malformed OPT record: {}", e.getMessage());
                header = header.withRcode(ErrorCodes.FORMERROR);
                return;
            }

            applyOptRecordEffects(clientIPaddress);
        }
    }

    private void applyOptRecordEffects(final String clientIPaddress) {
        //process and transform? optrr for a resonse
        // need to set the RCODE in header for the response needs to be FORMERR
        if(optrr.hasFormErr()){
            header = header.withRcode(ErrorCodes.FORMERROR);
            return;
        }

        if(optrr.hasCookie()) {
            try {
                optrr = optrr.withServerCookie(clientIPaddress);
            } catch (UnsupportedEncodingException e) {
                logger.error(e);
            }
        }
    }

    byte[] buildResponseQueries() {
        byte[] questions = new byte[0];
        for(Question query: this.getQueries()) {
            questions = Utils.combine(questions, DnsNameCodec.convertString(query.name()));
            questions = Utils.combine(questions, Utils.getTwoBytes(query.typeCode(), 2));
            questions = Utils.combine(questions, Utils.getTwoBytes(query.qclass(), 2));
        }
        return questions;
    }
}
