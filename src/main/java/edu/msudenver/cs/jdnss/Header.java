package edu.msudenver.cs.jdnss;

import lombok.*;
import org.apache.logging.log4j.Logger;

import java.util.Arrays;

@ToString
@EqualsAndHashCode
class Header {
    private final Logger logger = JDNSS.logger;

    private static final int MAXIMUM_VALUE_FOR_TWO_BYTES = 0xffff; // the counts are 16 bits

    private static final int QR_BIT = 0x00008000;
    private static final int OPCODE_BITS = 0x00007800;
    private static final int AA_BIT = 0x00000400;
    private static final int TC_BIT = 0x00000200;
    private static final int RD_BIT = 0x00000100;
    private static final int RA_BIT = 0x00000080;
    private static final int AD_BIT = 0x00000020;
    private static final int CD_BIT = 0x00000010;
    private static final int RCODE_BITS = 0x0000000F;


    // http://www.networksorcery.com/enp/protocol/dns.htm
    @Getter private byte[] header = new byte[12];
    @Getter private final int id;
    @Getter private final int opcode;
    @Getter private final int numQuestions;
    @Getter private int numAnswers;
    @Getter private int numAuthorities;
    @Getter private int numAdditionals;
    @Getter private int rcode;
    @Getter private boolean TC; // truncation
    @Getter private boolean QR; // query
    @Getter private boolean AA; // authoritative answer
    @Getter private boolean RA; // recursion available

    @Getter private final boolean RD; // recursion desired
    @Getter private boolean AD; // authenticated data
    @Getter private final boolean CD; // checking disabled

    void incrementNumAnswers() {
        numAnswers++;
    }

    void setAuthorityCount(final int count) {
        numAuthorities = count;
    }

    void setAdditionalCount(final int count) {
        numAdditionals = count;
    }

    /**
     * The whole reply didn't fit, so it will carry only the question (and
     * an OPT record, which Response counts when it sets the additional
     * count).  TC tells the client to ask again over TCP.
     */
    void markTruncatedToQuestionOnly() {
        TC = true;
        numAnswers = 0;
        numAuthorities = 0;
        numAdditionals = 0;
    }

    void markRefused() {
        AA = false;
        rcode = ErrorCodes.REFUSED.getCode();
    }

    /** For a referral: the servers named in it are the authority, not us. */
    void markNotAuthoritative() {
        AA = false;
    }

    void markNameError() {
        rcode = ErrorCodes.NAMEERROR.getCode();
    }

    void markNoError() {
        rcode = ErrorCodes.NOERROR.getCode();
    }

    void markFormatError() {
        rcode = ErrorCodes.FORMERROR.getCode();
    }

    void markNotImplemented() {
        rcode = ErrorCodes.NOTIMPL.getCode();
    }

    void markYxrrset() {
        rcode = ErrorCodes.YXRRSET.getCode();
    }

    void markServerError() {
        rcode = ErrorCodes.SERVFAIL.getCode();
    }

    void build() {
        checkValidity();

        header[0] = Utils.getByte(id, 2);
        header[1] = Utils.getByte(id, 1);
        header[2] = (byte) (
            (QR ? 128 : 0) |
            (opcode << 3) |
            (AA ? 4 : 0) |
            (TC ? 2 : 0) |
            (RD ? 1 : 0)
        );
        header[3] = (byte) (
            (RA ? 128 : 0) |
            (AD ? 32 : 0) |
            (CD ? 16 : 0) |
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
    }

    // Checks our own reply before it is sent.  Never used on requests: they
    // come from the network, and are validated by Query, not by asserts.
    private void checkValidity() {
        boolean good = false;
        for (ErrorCodes errorCode : ErrorCodes.values()) {
            if (rcode == errorCode.getCode()) {
                good = true;
                break;
            }
        }
        assert good;

        assert numAnswers >= 0 && numAnswers <= MAXIMUM_VALUE_FOR_TWO_BYTES;
        assert numAuthorities >= 0 && numAuthorities <= MAXIMUM_VALUE_FOR_TWO_BYTES;
        assert numAdditionals >= 0 && numAdditionals <= MAXIMUM_VALUE_FOR_TWO_BYTES;
        assert numAdditionals >= 0 && numAdditionals <= MAXIMUM_VALUE_FOR_TWO_BYTES;
    }

    Header(byte buffer[]) {
        final int HEADER_LENGTH = 12;
        // only grab the header from the query
        this.header = Arrays.copyOf(buffer, HEADER_LENGTH);

        id             = Utils.addThem(buffer[0], buffer[1]);
        numQuestions   = Utils.addThem(buffer[4], buffer[5]);
        numAnswers     = Utils.addThem(buffer[6], buffer[7]);
        numAuthorities = Utils.addThem(buffer[8], buffer[9]);
        numAdditionals = Utils.addThem(buffer[10], buffer[11]);

        // These come from the network, so nothing here is asserted: Query
        // decides what to do with a request that isn't an ordinary query.
        int flags = Utils.addThem(buffer[2], buffer[3]);

        QR =      (flags & QR_BIT) != 0;
        opcode =  (flags & OPCODE_BITS) >> 11;
        AA =      (flags & AA_BIT) != 0;
        TC =      (flags & TC_BIT) != 0;
        RD =      (flags & RD_BIT) != 0;
        RA =      (flags & RA_BIT) != 0;
        AD =      (flags & AD_BIT) != 0;
        // can't assert because nslookup doesn't set this but dig does
        // so, we have to unset it
        AD = false;
        CD =      (flags & CD_BIT) != 0;
        // A query's RCODE has no meaning, and this field is where Query
        // records problems it finds (FORMERR, NOTIMP), so start from
        // NOERROR rather than trusting whatever the client sent.
        rcode =   ErrorCodes.NOERROR.getCode();
    }

    Header(@NonNull final Header requestHeader) {
        this(requestHeader, requestHeader.numQuestions);
    }

    /**
     * @param numQuestions how many questions the reply echoes, which can
     *                     be fewer than the request claimed if it was malformed
     */
    Header(@NonNull final Header requestHeader, final int numQuestions) {
        this.id = requestHeader.id;
        this.opcode = requestHeader.opcode;
        this.numQuestions = numQuestions;

        numAnswers = 0;
        numAuthorities = 0;
        numAdditionals = 0;
        rcode = ErrorCodes.NOERROR.getCode();
        TC = false;

        // Response defaults: QR/AA set, RA unset.
        QR = true;
        RA = false;
        AD = false;

        // AA, RD and CD are defined only for an ordinary QUERY (opcode 0).
        // A reply to any other opcode leaves them clear, whatever the
        // request set.
        final boolean ordinaryQuery = 0 == opcode;
        AA = ordinaryQuery;
        RD = ordinaryQuery && requestHeader.RD;
        CD = ordinaryQuery && requestHeader.CD;

        build();
    }
}
