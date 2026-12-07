package edu.msudenver.cs.jdnss;

/**
 * A DNS message's 12-byte header (RFC 1035 section 4.1.1).  A request's is
 * read by parse(); a reply's starts from replyTo(), and each change makes
 * a new Header rather than altering this one.
 *
 * @param response QR: a reply, not a query
 * @param authoritative AA: the answer comes from the zone's own server
 * @param truncated TC: the reply didn't fit; ask again over TCP
 * @param recursionDesired RD: the client would like a full answer
 * @param recursionAvailable RA: this server will look names up elsewhere
 * @param authenticData AD: every record was checked with DNSSEC
 * @param checkingDisabled CD: the client will check signatures itself
 * @param rcode the response code: an ErrorCodes code
 */
record Header(int id, boolean response, int opcode, boolean authoritative, boolean truncated,
              boolean recursionDesired, boolean recursionAvailable, boolean authenticData,
              boolean checkingDisabled, int rcode, int numQuestions, int numAnswers,
              int numAuthorities, int numAdditionals) {
    static final int LENGTH = 12;

    private static final int MAXIMUM_VALUE_FOR_TWO_BYTES = 0xffff; // the counts are 16 bits

    private static final int QR_BIT = 0x00008000;
    private static final int OPCODE_BITS = 0x00007800;
    private static final int AA_BIT = 0x00000400;
    private static final int TC_BIT = 0x00000200;
    private static final int RD_BIT = 0x00000100;
    private static final int RA_BIT = 0x00000080;
    private static final int CD_BIT = 0x00000010;

    /** The header at the start of a request.  The buffer must hold at least 12 bytes. */
    static Header parse(final byte[] buffer) {
        // These come from the network, so nothing here is asserted: Query
        // decides what to do with a request that isn't an ordinary query.
        final int flags = Utils.addThem(buffer[2], buffer[3]);

        return new Header(
                Utils.addThem(buffer[0], buffer[1]),
                (flags & QR_BIT) != 0,
                (flags & OPCODE_BITS) >> 11,
                (flags & AA_BIT) != 0,
                (flags & TC_BIT) != 0,
                (flags & RD_BIT) != 0,
                (flags & RA_BIT) != 0,
                // nslookup doesn't set AD but dig does, and it means nothing
                // in a request to us, so it is always cleared.
                false,
                (flags & CD_BIT) != 0,
                // A query's RCODE has no meaning, and this field is where Query
                // records problems it finds (FORMERR, NOTIMP), so start from
                // NOERROR rather than trusting whatever the client sent.
                ErrorCodes.NOERROR.code,
                Utils.addThem(buffer[4], buffer[5]),
                Utils.addThem(buffer[6], buffer[7]),
                Utils.addThem(buffer[8], buffer[9]),
                Utils.addThem(buffer[10], buffer[11]));
    }

    /**
     * The header of our reply to a request with this header, before any
     * records are added.
     *
     * @param numQuestions how many questions the reply echoes, which can
     *                     be fewer than the request claimed if it was malformed
     */
    static Header replyTo(final Header request, final int numQuestions) {
        // AA, RD and CD are defined only for an ordinary QUERY (opcode 0).
        // A reply to any other opcode leaves them clear, whatever the
        // request set.
        final boolean ordinaryQuery = 0 == request.opcode;
        return new Header(request.id, true, request.opcode, ordinaryQuery, false,
                ordinaryQuery && request.recursionDesired, false, false,
                ordinaryQuery && request.checkingDisabled,
                ErrorCodes.NOERROR.code, numQuestions, 0, 0, 0);
    }

    /** This header, with a response code such as ErrorCodes.NAMEERROR. */
    Header withRcode(final ErrorCodes code) {
        return new Header(id, response, opcode, authoritative, truncated, recursionDesired,
                recursionAvailable, authenticData, checkingDisabled, code.code,
                numQuestions, numAnswers, numAuthorities, numAdditionals);
    }

    /** This header, not authoritative: for a referral, or a refusal. */
    Header notAuthoritative() {
        return new Header(id, response, opcode, false, truncated, recursionDesired,
                recursionAvailable, authenticData, checkingDisabled, rcode,
                numQuestions, numAnswers, numAuthorities, numAdditionals);
    }

    /**
     * This header for a reply that didn't fit, so it will carry only the
     * question (and an OPT record, which is counted by withCounts).  TC
     * tells the client to ask again over TCP.
     */
    Header truncatedToQuestionOnly() {
        return new Header(id, response, opcode, authoritative, true, recursionDesired,
                recursionAvailable, authenticData, checkingDisabled, rcode,
                numQuestions, 0, 0, 0);
    }

    /** This header, counting these records. */
    Header withCounts(final int answers, final int authorities, final int additionals) {
        return new Header(id, response, opcode, authoritative, truncated, recursionDesired,
                recursionAvailable, authenticData, checkingDisabled, rcode,
                numQuestions, answers, authorities, additionals);
    }

    /** The header as it goes on the wire. */
    byte[] toBytes() {
        checkValidity();

        final byte[] header = new byte[LENGTH];
        header[0] = Utils.getByte(id, 2);
        header[1] = Utils.getByte(id, 1);
        header[2] = (byte) (
            (response ? 128 : 0) |
            (opcode << 3) |
            (authoritative ? 4 : 0) |
            (truncated ? 2 : 0) |
            (recursionDesired ? 1 : 0)
        );
        header[3] = (byte) (
            (recursionAvailable ? 128 : 0) |
            (authenticData ? 32 : 0) |
            (checkingDisabled ? 16 : 0) |
            rcode
        );

        header[4] = Utils.getByte(numQuestions, 2);
        header[5] = Utils.getByte(numQuestions, 1);
        header[6] = Utils.getByte(numAnswers, 2);
        header[7] = Utils.getByte(numAnswers, 1);
        header[8] = Utils.getByte(numAuthorities, 2);
        header[9] = Utils.getByte(numAuthorities, 1);
        header[10] = Utils.getByte(numAdditionals, 2);
        header[11] = Utils.getByte(numAdditionals, 1);
        return header;
    }

    // Checks our own reply before it is sent.  Never used on requests: they
    // come from the network, and are validated by Query, not by asserts.
    private void checkValidity() {
        boolean good = false;
        for (ErrorCodes errorCode : ErrorCodes.values()) {
            if (rcode == errorCode.code) {
                good = true;
                break;
            }
        }
        assert good;

        assert numAnswers >= 0 && numAnswers <= MAXIMUM_VALUE_FOR_TWO_BYTES;
        assert numAuthorities >= 0 && numAuthorities <= MAXIMUM_VALUE_FOR_TWO_BYTES;
        assert numAdditionals >= 0 && numAdditionals <= MAXIMUM_VALUE_FOR_TWO_BYTES;
    }
}
