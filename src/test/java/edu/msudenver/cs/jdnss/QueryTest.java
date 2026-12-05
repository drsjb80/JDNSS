package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;

public class QueryTest
{
    private final byte[] buffer = {(byte) 0xaa, (byte) 0xd8, (byte) 0x01, (byte) 0x00,
            (byte) 0x00, (byte) 0x01, (byte) 0x00, (byte) 0x00,
            (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00,
            (byte) 0x03, (byte) 0x77, (byte) 0x77, (byte) 0x77,
            (byte) 0x04, (byte) 0x74, (byte) 0x65, (byte) 0x73,
            (byte) 0x74, (byte) 0x03, (byte) 0x63, (byte) 0x6f,
            (byte) 0x6d, (byte) 0x00, (byte) 0x00, (byte) 0x01,
            (byte) 0x00, (byte) 0x01};
    @SuppressWarnings("unused")
    private byte[] header = {(byte) 0xaa, (byte) 0xd8, (byte) 0x01, (byte) 0x00,
            (byte) 0x00, (byte) 0x01, (byte) 0x00, (byte) 0x00,
            (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00,
            };
    private final byte[] digBuffer = {
            (byte) 0x6b, (byte) 0xcd, (byte) 0x01, (byte) 0x20,
            (byte) 0x00, (byte) 0x01, (byte) 0x00, (byte) 0x00,
            (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x01,
            (byte) 0x03, (byte) 0x77, (byte) 0x77, (byte) 0x77,
            (byte) 0x04, (byte) 0x74, (byte) 0x65, (byte) 0x73,
            (byte) 0x74, (byte) 0x03, (byte) 0x63, (byte) 0x6f,
            (byte) 0x6d, (byte) 0x00, (byte) 0x00, (byte) 0x01,
            (byte) 0x00, (byte) 0x01, (byte) 0x00, (byte) 0x00,
            (byte) 0x29, (byte) 0x10, (byte) 0x00, (byte) 0x00,
            (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00,
            (byte) 0x0c, (byte) 0x00, (byte) 0x0a, (byte) 0x00,
            (byte) 0x08, (byte) 0xc2, (byte) 0x0f, (byte) 0xef,
            (byte) 0xfa, (byte) 0xb4, (byte) 0xa5, (byte) 0xdf,
            (byte) 0x5e};
    private final byte[] digBufferDNSSEC = {
            (byte) 0xdd, (byte) 0xfc, (byte) 0x01, (byte) 0x20,
            (byte) 0x00, (byte) 0x01, (byte) 0x00, (byte) 0x00,
            (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x01,
            (byte) 0x03, (byte) 0x77, (byte) 0x77, (byte) 0x77,
            (byte) 0x04, (byte) 0x74, (byte) 0x65, (byte) 0x73,
            (byte) 0x74, (byte) 0x03, (byte) 0x63, (byte) 0x6f,
            (byte) 0x6d, (byte) 0x00, (byte) 0x00, (byte) 0x01,
            (byte) 0x00, (byte) 0x01, (byte) 0x00, (byte) 0x00,
            (byte) 0x29, (byte) 0x10, (byte) 0x00, (byte) 0x00,
            (byte) 0x00, (byte) 0x80, (byte) 0x00, (byte) 0x00,
            (byte) 0x0c, (byte) 0x00, (byte) 0x0a, (byte) 0x00,
            (byte) 0x08, (byte) 0x13, (byte) 0xf2, (byte) 0xcb,
            (byte) 0x9f, (byte) 0x2a, (byte) 0x20, (byte) 0xf7,
            (byte) 0x68};

    private final Query query = new Query(buffer);
    private final Query digQuery = new Query(digBuffer);
    private final Query digQueryDNSSEC = new Query(digBufferDNSSEC);

    @Before
    public void setUp() {
        query.parseQueries("");
        digQuery.parseQueries("");
        digQueryDNSSEC.parseQueries("");
    }

    @Test
    public void Query() {
        Assert.assertEquals(1, query.getHeader().getNumQuestions());
        Assert.assertEquals(1, digQuery.getHeader().getNumQuestions());
        Assert.assertEquals(1, digQuery.getHeader().getNumAdditionals());
        Assert.assertEquals(1, digQueryDNSSEC.getHeader().getNumQuestions());
        Assert.assertEquals(1, digQueryDNSSEC.getHeader().getNumAdditionals());
    }

    @Test
    public void parseQueries() {
        Assert.assertFalse(digQuery.getOptrr().isDNSSEC());
        Assert.assertTrue(digQueryDNSSEC.getOptrr().isDNSSEC());
    }

    @Test
    public void malformedCookieOptionMarksFormatErrorAndSkipsServerCookie() {
        byte[] malformed = Arrays.copyOf(digBuffer, digBuffer.length + 1);
        malformed[44] = (byte) 0x09;
        malformed[malformed.length - 1] = (byte) 0x00;

        Query malformedQuery = new Query(malformed);
        malformedQuery.parseQueries("/0:0:0:0:0:");

        Assert.assertEquals(ErrorCodes.FORMERROR.getCode(),
                malformedQuery.getHeader().getRcode());
        // The 9-byte cookie option now runs past the OPT record's end, so the
        // OPT is rejected whole and no server cookie is made.
        Assert.assertNull(malformedQuery.getOptrr());
    }

    @Test
    public void getBuffer()  {
        Assert.assertTrue(Arrays.equals(buffer, query.getBuffer()));
    }

    @Test
    public void unknownQuestionTypeParsesAndIsEchoed() {
        Query unknown = new Query(new WireBytes().header(1, 0x0100, 1, 0, 0, 0)
                .name("example.com").u16(65).u16(1).toByteArray());

        unknown.parseQueries("");

        Queries question = unknown.getQueries()[0];
        Assert.assertFalse(question.isKnownType());
        Assert.assertNull(question.getType());
        Assert.assertEquals(65, question.getTypeCode());
        byte[] echoed = unknown.buildResponseQueries();
        Assert.assertEquals(65, echoed[echoed.length - 3]);
    }

    @Test
    public void knownQuestionTypeKeepsItsRRCode() {
        Query known = new Query(new WireBytes().header(1, 0x0100, 1, 0, 0, 0)
                .name("example.com").u16(28).u16(1).toByteArray());

        known.parseQueries("");

        Assert.assertTrue(known.getQueries()[0].isKnownType());
        Assert.assertEquals(RRCode.AAAA, known.getQueries()[0].getType());
        Assert.assertEquals(28, known.getQueries()[0].getTypeCode());
    }

    @Test
    public void getQueries() {
        Queries[] queries = query.getQueries();
        Assert.assertEquals(1, queries.length);
        Assert.assertEquals("www.test.com", queries[0].getName());
        Assert.assertEquals(RRCode.A, queries[0].getType());
        Assert.assertEquals(1, queries[0].getQclass());

        Queries[] bindQueries = digQuery.getQueries();
        Assert.assertEquals(1, bindQueries.length);
        Assert.assertEquals(1, digQuery.getHeader().getNumAdditionals());
        Assert.assertEquals("www.test.com", bindQueries[0].getName());
        Assert.assertEquals(RRCode.A, bindQueries[0].getType());
        Assert.assertEquals(1, bindQueries[0].getQclass());
        // Assert.assertEquals(Utils.OPT, bindQueries[1].getType());
        // Assert.assertEquals(1, bindQueries[1].getQclass());
    }

    @Test
    public void testBuildResponseQueries() {
        byte[] questions = query.buildResponseQueries();
        Assert.assertNotNull(questions);
        Assert.assertTrue(questions.length > 0);
        Assert.assertTrue(questions.length > 13);
        Assert.assertEquals(0x03, questions[0]);
        Assert.assertEquals(0x77, questions[1]);
        Assert.assertEquals(0x65, questions[6]);
        Assert.assertEquals(0x6f, questions[11]);
        Assert.assertEquals(0x00, questions[13]);
        Assert.assertEquals(0x01, questions[17]);
    }

    @Test
    public void getZone() {
    }
}
