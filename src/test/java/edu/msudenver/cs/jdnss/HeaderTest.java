package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

public class HeaderTest {

    /*
      0  1  2  3  4  5  6  7  8  9  0  1  2  3  4  5
    +--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
    |                      ID                       |
    +--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
    |QR|   Opcode  |AA|TC|RD|RA|   Z    |   RCODE   |
    +--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
    |                    QDCOUNT                    |   Queries
    +--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
    |                    ANCOUNT                    |   Answers
    +--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
    |                    NSCOUNT                    |   Authorities
    +--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
    |                    ARCOUNT                    |   Additionals
    +--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
     */

    @Test
    public void goodConstructor() {
        byte[] one = {0, 1, // ID
                0, 0,       // Flags
                0, 1,       // Queries
                0, 0,       // Answers
                0, 0,       // Authorities
                0, 0        // Additionals
        };

        Header header = Header.parse(one);
        Assert.assertEquals(1, header.id());

        Assert.assertFalse(header.response());
        Assert.assertEquals(0, header.opcode());
        Assert.assertFalse(header.authoritative());
        Assert.assertFalse(header.truncated());
        Assert.assertFalse(header.recursionDesired());
        Assert.assertFalse(header.recursionAvailable());
        Assert.assertEquals(0, header.rcode());

        Assert.assertEquals(1, header.numQuestions());
        Assert.assertEquals(0, header.numAnswers());
        Assert.assertEquals(0, header.numAuthorities());
        Assert.assertEquals(0, header.numAdditionals());
    }

    /*
    Header only reads the twelve bytes.  It used to assert that they looked
    like an ordinary query, but they come from the network, and with
    assertions on a failed assert threw inside the worker thread and the
    client got no reply at all.  Query now decides what such requests get
    (FORMERR, NOTIMP, or nothing for a response): see RequestValidationTest.
    */

    private static Header headerWith(final int flagsHigh, final int flagsLow,
                                     final int questions, final int answers) {
        byte[] one = {0, 1, // ID
                (byte) flagsHigh, (byte) flagsLow, // Flags
                0, (byte) questions, // Queries
                0, (byte) answers,   // Answers
                0, 0,       // Authorities
                0, 0        // Additionals
        };
        return Header.parse(one);
    }

    @Test
    public void noQueries() {
        Assert.assertEquals(0, headerWith(0, 0, 0, 0).numQuestions());
    }

    @Test
    public void sendAnswers() {
        Assert.assertEquals(1, headerWith(0, 0, 1, 1).numAnswers());
    }

    @Test
    public void badAA() {
        Assert.assertTrue(headerWith(4, 0, 1, 0).authoritative());
    }

    @Test
    public void badTC() {
        Assert.assertTrue(headerWith(2, 0, 1, 0).truncated());
    }

    @Test
    public void badRA() {
        Assert.assertTrue(headerWith(0, 128, 1, 0).recursionAvailable());
    }

    @Test
    public void rcodeFromTheClientIsIgnored() {
        // The RCODE field is where Query records FORMERR or NOTIMP for the
        // reply, so a client must not be able to set it.
        Assert.assertEquals(0, headerWith(0, 1, 1, 0).rcode());
    }

    @Test
    public void opcodeIsRead() {
        Assert.assertEquals(4, headerWith(4 << 3, 0, 1, 0).opcode()); // NOTIFY
    }

    @Test
    public void aReplyMayHoldMoreThan255Records() {
        // The counts are 16-bit; the old sanity check capped them at 255,
        // so a large reply failed an assertion instead of being sent.
        Header request = headerWith(0, 0, 1, 0);
        Header reply = Header.replyTo(request, request.numQuestions()).withCounts(300, 0, 0);

        Assert.assertEquals(300, reply.numAnswers());
        Assert.assertEquals(1, reply.toBytes()[6]);        // 300 = 0x012c
        Assert.assertEquals(0x2c, reply.toBytes()[7]);
    }

    @Test
    public void getHeader() {
    }
}