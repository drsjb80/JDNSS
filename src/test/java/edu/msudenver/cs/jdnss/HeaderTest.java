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

        Header header = new Header(one);
        Assert.assertEquals(1, header.getId());

        Assert.assertFalse(header.isQR());
        Assert.assertEquals(0, header.getOpcode());
        Assert.assertFalse(header.isAA());
        Assert.assertFalse(header.isTC());
        Assert.assertFalse(header.isRD());
        Assert.assertFalse(header.isRA());
        Assert.assertEquals(0, header.getRcode());

        Assert.assertEquals(1, header.getNumQuestions());
        Assert.assertEquals(0, header.getNumAnswers());
        Assert.assertEquals(0, header.getNumAuthorities());
        Assert.assertEquals(0, header.getNumAdditionals());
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
        return new Header(one);
    }

    @Test
    public void noQueries() {
        Assert.assertEquals(0, headerWith(0, 0, 0, 0).getNumQuestions());
    }

    @Test
    public void sendAnswers() {
        Assert.assertEquals(1, headerWith(0, 0, 1, 1).getNumAnswers());
    }

    @Test
    public void badAA() {
        Assert.assertTrue(headerWith(4, 0, 1, 0).isAA());
    }

    @Test
    public void badTC() {
        Assert.assertTrue(headerWith(2, 0, 1, 0).isTC());
    }

    @Test
    public void badRA() {
        Assert.assertTrue(headerWith(0, 128, 1, 0).isRA());
    }

    @Test
    public void rcodeFromTheClientIsIgnored() {
        // The RCODE field is where Query records FORMERR or NOTIMP for the
        // reply, so a client must not be able to set it.
        Assert.assertEquals(0, headerWith(0, 1, 1, 0).getRcode());
    }

    @Test
    public void opcodeIsRead() {
        Assert.assertEquals(4, headerWith(4 << 3, 0, 1, 0).getOpcode()); // NOTIFY
    }

    @Test
    public void aReplyMayHoldMoreThan255Records() {
        // The counts are 16-bit; the old sanity check capped them at 255,
        // so a large reply failed an assertion instead of being sent.
        Header reply = new Header(headerWith(0, 0, 1, 0));
        for (int i = 0; i < 300; i++) {
            reply.incrementNumAnswers();
        }
        reply.build();

        Assert.assertEquals(300, reply.getNumAnswers());
        Assert.assertEquals(1, reply.getHeader()[6]);        // 300 = 0x012c
        Assert.assertEquals(0x2c, reply.getHeader()[7]);
    }

    @Test
    public void getHeader() {
    }
}