package edu.msudenver.cs.jdnss;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

/**
 * What the authoritative server does with requests that aren't ordinary
 * queries.  Each should get the reply the RFCs call for, or deliberately
 * none, never an exception that silently loses the reply.
 *
 * Every reply is parsed back with DnsMessage, so a reply that is itself
 * malformed fails the test too.
 */
public class RequestValidationTest {
    private static final String ZONE = "test.com";
    private static final int TYPE_A = 1;
    private static final int TYPE_SOA = 6;
    private static final int TYPE_OPT = 41;
    private static final int TYPE_TSIG = 250;
    private static final int CLASS_IN = 1;

    private static final int NOERROR = 0;
    private static final int FORMERR = 1;
    private static final int NOTIMP = 4;
    private static final int REFUSED = 5;
    private static final int TYPE_IXFR = 251;
    private static final int TYPE_AXFR = 252;

    private static final int RD = 0x0100;
    private static final int QR = 0x8000;
    private static final int OPCODE_NOTIFY = 4 << 11;

    private static final String BIG = "big.test.com";
    private static final int BIG_RRSET_SIZE = 60;
    private static final String MAIL = "mail.test.com";
    private static final int TYPE_MX = 15;
    private static final int TC = 0x0200;
    private static final int OPCODE_UNKNOWN = 15 << 11;
    private static final int AA = 0x0400;
    private static final int CD = 0x0010;

    private Map<String, Zone> originalZones;

    @Before
    public void setUp() throws Exception {
        Map<String, Zone> live = bindZones();
        originalZones = new HashMap<>(live);
        live.clear();
        BindZone zone = new BindZone(ZONE);
        zone.add(ZONE, new SOARR(ZONE, "ns1.test.com", "hostmaster.test.com",
                1, 7200, 3600, 1209600, 3600, 3600));
        zone.add(ZONE, new ARR(ZONE, 3600, "192.168.1.2"));
        // Enough addresses that the answer can't fit in 512 bytes.
        for (int i = 1; i <= BIG_RRSET_SIZE; i++) {
            zone.add(BIG, new ARR(BIG, 3600, "10.0.0." + i));
        }
        // One MX whose host has so many addresses that they can't all go
        // in the additional section of a 512-byte reply.
        zone.add(ZONE, new MXRR(ZONE, 3600, MAIL, 10));
        for (int i = 1; i <= BIG_RRSET_SIZE; i++) {
            zone.add(MAIL, new ARR(MAIL, 3600, "10.0.1." + i));
        }
        live.put(ZONE, zone);
    }

    @After
    public void tearDown() throws Exception {
        Map<String, Zone> live = bindZones();
        live.clear();
        live.putAll(originalZones);
    }

    private static BindZone zoneUnderTest() throws Exception {
        return (BindZone) bindZones().get(ZONE);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Zone> bindZones() throws Exception {
        Field field = JDNSS.class.getDeclaredField("bindZones");
        field.setAccessible(true);
        return (Map<String, Zone>) field.get(null);
    }

    // ---- building requests ----

    /** A header and one question for test.com A, followed by {@code additionals}. */
    private static WireBytes request(final int flags, final int additionalCount) {
        return new WireBytes().header(0x4242, flags, 1, 0, 0, additionalCount)
                .name(ZONE).u16(TYPE_A).u16(CLASS_IN);
    }

    /** An OPT record: version, then the given RDATA (EDNS options). */
    private static byte[] opt(final int version, final byte[] options) {
        return new WireBytes().u8(0).u16(TYPE_OPT).u16(1232).u8(0).u8(version).u16(0)
                .u16(options.length).bytes(options).toByteArray();
    }

    private static DnsMessage reply(final byte[] request) throws MalformedMessageException {
        Query query = new Query(request);
        query.parseQueries("/127.0.0.1");
        return DnsMessage.parse(new AuthoritativeQueryHandler().handle(query, null, true));
    }

    private static DnsMessage.WireRecord optIn(final DnsMessage reply) {
        for (DnsMessage.WireRecord record : reply.additionals()) {
            if (record.type() == TYPE_OPT) {
                return record;
            }
        }
        return null;
    }

    // ---- not queries at all: no reply ----

    @Test
    public void somethingShorterThanAHeaderIsNotAQuery() {
        Assert.assertThrows(IllegalArgumentException.class, () -> new Query(new byte[11]));
    }

    @Test
    public void aResponseIsNotAQuery() {
        // Answering responses could start an endless exchange between two
        // servers, so a packet with QR set is dropped.
        byte[] response = request(QR | RD, 0).toByteArray();

        Assert.assertThrows(IllegalArgumentException.class, () -> new Query(response));
    }

    // ---- answered normally ----

    @Test
    public void anOrdinaryQueryIsAnswered() throws Exception {
        DnsMessage reply = reply(request(RD, 0).toByteArray());

        Assert.assertEquals(NOERROR, reply.rcode());
        Assert.assertEquals(1, reply.answers().size());
    }

    @Test
    public void rcodeBitsInAQueryAreIgnored() throws Exception {
        // A query's RCODE means nothing; a client setting it to 1 must not
        // be able to make us answer FORMERR.
        DnsMessage reply = reply(request(RD | FORMERR, 0).toByteArray());

        Assert.assertEquals(NOERROR, reply.rcode());
        Assert.assertEquals(1, reply.answers().size());
    }

    @Test
    public void anAdditionalRecordWeDontSupportIsIgnored() throws Exception {
        // A TSIG-signed query: we can't check the signature, so we answer
        // as if it weren't there.
        byte[] tsig = new WireBytes().name("key.test.com").u16(TYPE_TSIG).u16(255).u32(0)
                .u16(2).u16(0).toByteArray();
        DnsMessage reply = reply(request(RD, 2).bytes(opt(0, new byte[0])).bytes(tsig).toByteArray());

        Assert.assertEquals(NOERROR, reply.rcode());
        Assert.assertEquals(1, reply.answers().size());
        Assert.assertNotNull(optIn(reply));
    }

    // ---- NOTIMP ----

    @Test
    public void notifyGetsNotImplemented() throws Exception {
        DnsMessage reply = reply(request(OPCODE_NOTIFY, 0).toByteArray());

        Assert.assertEquals(NOTIMP, reply.rcode());
        Assert.assertEquals(4, reply.opcode());
        Assert.assertEquals(1, reply.questions().size());
        Assert.assertTrue(reply.answers().isEmpty());
    }

    @Test
    public void anUnknownOpcodeGetsNotImplementedWithQueryOnlyFlagsClear() throws Exception {
        // AA, RD and CD mean something only in a QUERY, so a reply to any
        // other opcode leaves them clear even if the request set them.
        DnsMessage reply = reply(request(OPCODE_UNKNOWN | AA | RD | CD, 0).toByteArray());

        Assert.assertEquals(NOTIMP, reply.rcode());
        Assert.assertEquals(15, reply.opcode());
        Assert.assertEquals("AA, RD and CD clear", 0, reply.flags() & (AA | RD | CD));
    }

    // ---- FORMERR ----

    @Test
    public void aQueryWithNoQuestionGetsFormerr() throws Exception {
        DnsMessage reply = reply(new WireBytes().header(0x4242, RD, 0, 0, 0, 0).toByteArray());

        Assert.assertEquals(FORMERR, reply.rcode());
        Assert.assertTrue(reply.questions().isEmpty());
    }

    @Test
    public void twoQuestionsGetFormerrWithNoQuestionEchoed() throws Exception {
        // RFC 9619: a query asks one question.  A reply has only one RCODE
        // and one AA bit, so it can't answer two, and a reply must not
        // carry more than one question either.
        byte[] request = new WireBytes().header(0x4242, RD, 2, 0, 0, 0)
                .name(ZONE).u16(TYPE_A).u16(CLASS_IN)
                .name(BIG).u16(TYPE_A).u16(CLASS_IN).toByteArray();

        DnsMessage reply = reply(request);

        Assert.assertEquals(FORMERR, reply.rcode());
        Assert.assertTrue(reply.questions().isEmpty());
        Assert.assertTrue(reply.answers().isEmpty());
    }

    // ---- a query for a server cookie alone (RFC 7873 section 5.4) ----

    private static final int OPTION_COOKIE = 10;
    private static final byte[] CLIENT_COOKIE = {1, 2, 3, 4, 5, 6, 7, 8};

    /** A query with no question, and an OPT record holding {@code options}. */
    private static byte[] noQuestionWithOpt(final byte[] options) {
        return new WireBytes().header(0x4242, 0, 0, 0, 0, 1)
                .bytes(opt(0, options)).toByteArray();
    }

    /** The data of the COOKIE option in {@code opt}'s RDATA, or null. */
    private static byte[] cookieIn(final DnsMessage.WireRecord opt) {
        byte[] rdata = opt.rdata();
        int at = 0;
        while (at + 4 <= rdata.length) {
            int code = ((rdata[at] & 0xff) << 8) | (rdata[at + 1] & 0xff);
            int length = ((rdata[at + 2] & 0xff) << 8) | (rdata[at + 3] & 0xff);
            if (OPTION_COOKIE == code) {
                return java.util.Arrays.copyOfRange(rdata, at + 4, at + 4 + length);
            }
            at += 4 + length;
        }
        return null;
    }

    @Test
    public void aCookieOnlyQueryGetsAServerCookie() throws Exception {
        // No question, just a client cookie: the reply is NOERROR with no
        // records, and a COOKIE option with the client cookie and a server
        // cookie the client can use from now on.
        byte[] options = new WireBytes().u16(OPTION_COOKIE).u16(CLIENT_COOKIE.length)
                .bytes(CLIENT_COOKIE).toByteArray();

        DnsMessage reply = reply(noQuestionWithOpt(options));

        Assert.assertEquals(NOERROR, reply.rcode());
        Assert.assertTrue(reply.questions().isEmpty());
        Assert.assertTrue(reply.answers().isEmpty());
        Assert.assertTrue(reply.authorities().isEmpty());
        byte[] cookie = cookieIn(optIn(reply));
        Assert.assertNotNull("a COOKIE option", cookie);
        Assert.assertTrue("client and server cookie", cookie.length >= 16);
        Assert.assertArrayEquals(CLIENT_COOKIE, java.util.Arrays.copyOf(cookie, 8));
    }

    @Test
    public void noQuestionAndAnOptWithoutACookieGetsFormerr() throws Exception {
        Assert.assertEquals(FORMERR, reply(noQuestionWithOpt(new byte[0])).rcode());
    }

    @Test
    public void aCookieOnlyQueryWithAMalformedCookieGetsFormerr() throws Exception {
        // 12 bytes: longer than a client cookie, too short for a server one.
        byte[] options = new WireBytes().u16(OPTION_COOKIE).u16(12)
                .bytes(new byte[12]).toByteArray();

        Assert.assertEquals(FORMERR, reply(noQuestionWithOpt(options)).rcode());
    }

    @Test
    public void aQueryWithAnAnswerSectionGetsFormerr() throws Exception {
        byte[] request = new WireBytes().header(0x4242, RD, 1, 1, 0, 0)
                .name(ZONE).u16(TYPE_A).u16(CLASS_IN)
                .name(ZONE).u16(TYPE_A).u16(CLASS_IN).u32(60).u16(4).u32(0x01020304)
                .toByteArray();

        Assert.assertEquals(FORMERR, reply(request).rcode());
    }

    @Test
    public void aTruncatedQuestionGetsFormerrWithNoQuestionEchoed() throws Exception {
        // The header promises a question that isn't all there.  The reply
        // must not claim to echo one.
        byte[] whole = request(RD, 0).toByteArray();
        byte[] cut = java.util.Arrays.copyOf(whole, whole.length - 3);

        DnsMessage reply = reply(cut);

        Assert.assertEquals(FORMERR, reply.rcode());
        Assert.assertTrue(reply.questions().isEmpty());
    }

    @Test
    public void twoOptRecordsGetFormerr() throws Exception {
        // RFC 6891 section 6.1.1: more than one OPT is a format error.
        byte[] request = request(RD, 2).bytes(opt(0, new byte[0])).bytes(opt(0, new byte[0]))
                .toByteArray();

        Assert.assertEquals(FORMERR, reply(request).rcode());
    }

    @Test
    public void anOptNotOwnedByTheRootGetsFormerr() throws Exception {
        byte[] badOpt = new WireBytes().name("test.com").u16(TYPE_OPT).u16(1232).u32(0).u16(0)
                .toByteArray();

        Assert.assertEquals(FORMERR, reply(request(RD, 1).bytes(badOpt).toByteArray()).rcode());
    }

    @Test
    public void anEdnsOptionRunningPastTheOptGetsFormerr() throws Exception {
        // Option 100 claims 10 bytes, but the OPT's RDATA has room for only 2.
        byte[] options = new WireBytes().u16(100).u16(10).u16(0xabcd).toByteArray();

        Assert.assertEquals(FORMERR, reply(request(RD, 1).bytes(opt(0, options)).toByteArray())
                .rcode());
    }

    // ---- REFUSED: zone transfers are left out on purpose ----

    /** A query for test.com with the given type. */
    private static byte[] askFor(final int type) {
        return new WireBytes().header(0x4242, 0, 1, 0, 0, 0)
                .name(ZONE).u16(type).u16(CLASS_IN).toByteArray();
    }

    @Test
    public void axfrIsRefused() throws Exception {
        // JDNSS doesn't do zone transfers.  Answering REFUSED tells the
        // client so plainly, instead of a lone SOA that looks like the start
        // of a transfer that never finishes.
        DnsMessage reply = reply(askFor(TYPE_AXFR));

        Assert.assertEquals(REFUSED, reply.rcode());
        Assert.assertTrue(reply.answers().isEmpty());
        Assert.assertTrue(reply.authorities().isEmpty());
        Assert.assertEquals(1, reply.questions().size());
    }

    @Test
    public void ixfrIsRefused() throws Exception {
        DnsMessage reply = reply(askFor(TYPE_IXFR));

        Assert.assertEquals(REFUSED, reply.rcode());
        Assert.assertTrue(reply.answers().isEmpty());
        Assert.assertTrue(reply.authorities().isEmpty());
    }

    // ---- the client's UDP size limit ----

    /** A UDP query for big.test.com A, with an OPT offering {@code payload} bytes, or none. */
    private static byte[] askForBig(final Integer payload) {
        WireBytes request = new WireBytes().header(0x4242, 0, 1, 0, 0, null == payload ? 0 : 1)
                .name(BIG).u16(TYPE_A).u16(CLASS_IN);
        if (null != payload) {
            request.u8(0).u16(TYPE_OPT).u16(payload).u32(0).u16(0);
        }
        return request.toByteArray();
    }

    private static byte[] rawReply(final byte[] request) {
        Query query = new Query(request);
        query.parseQueries("/127.0.0.1");
        return new AuthoritativeQueryHandler().handle(query, null, true);
    }

    @Test
    public void aReplyTooBigForEdns512IsTruncatedToFit() throws Exception {
        // RFC 6891 section 7 and RFC 2181 section 9: never send more than
        // the client said it can take.  Set TC so it asks again over TCP.
        byte[] raw = rawReply(askForBig(512));
        DnsMessage reply = DnsMessage.parse(raw);

        Assert.assertTrue("at most 512 bytes, got " + raw.length, raw.length <= 512);
        Assert.assertEquals(TC, reply.flags() & TC);
        Assert.assertTrue(reply.answers().isEmpty());
        Assert.assertEquals(1, reply.questions().size());
        Assert.assertNotNull("still has our OPT record", optIn(reply));
    }

    @Test
    public void aClientOfferingMoreThan1232BytesGetsAtMost1232() throws Exception {
        // We say we take 1232 bytes over UDP (DNS Flag Day 2020), and send no
        // more than that either: bigger replies are split into IP fragments,
        // which are often lost.
        byte[] request = askForBig(4096);
        Query overTcp = new Query(request);
        overTcp.parseQueries("/127.0.0.1");
        byte[] whole = new AuthoritativeQueryHandler().handle(overTcp, null, false);
        Assert.assertTrue("the whole reply is over 1232 bytes", whole.length > 1232);

        byte[] raw = rawReply(request);

        Assert.assertTrue("at most 1232 bytes, got " + raw.length, raw.length <= 1232);
        Assert.assertEquals(TC, DnsMessage.parse(raw).flags() & TC);
    }

    @Test
    public void aFormerrForABadCookieStillHasAnOpt() throws Exception {
        // RFC 6891 section 7: a reply to a request with an OPT has one too,
        // so the client knows we speak EDNS.  The bad cookie isn't echoed.
        byte[] options = new WireBytes().u16(OPTION_COOKIE).u16(12)
                .bytes(new byte[12]).toByteArray();
        DnsMessage reply = reply(noQuestionWithOpt(options));

        Assert.assertEquals(FORMERR, reply.rcode());
        Assert.assertNotNull("an OPT record", optIn(reply));
        Assert.assertNull("no cookie", cookieIn(optIn(reply)));
    }

    @Test
    public void aReplyTooBigWithoutEdnsIsTruncatedTo512() throws Exception {
        byte[] raw = rawReply(askForBig(null));

        Assert.assertTrue("at most 512 bytes, got " + raw.length, raw.length <= 512);
        Assert.assertEquals(TC, DnsMessage.parse(raw).flags() & TC);
    }

    @Test
    public void anEdnsSizeBelow512IsTreatedAs512() throws Exception {
        // RFC 6891 section 6.2.3: values below 512 mean 512.  The SOA
        // answer is over 100 bytes but well under 512, so it's sent whole.
        byte[] raw = rawReply(new WireBytes().header(0x4242, 0, 1, 0, 0, 1)
                .name(ZONE).u16(TYPE_SOA).u16(CLASS_IN)
                .u8(0).u16(TYPE_OPT).u16(100).u32(0).u16(0).toByteArray());
        DnsMessage reply = DnsMessage.parse(raw);

        Assert.assertTrue("over 100 bytes, got " + raw.length, raw.length > 100);
        Assert.assertEquals(0, reply.flags() & TC);
        Assert.assertEquals(1, reply.answers().size());
    }

    /** A UDP query for test.com MX, with an OPT offering {@code payload} bytes. */
    private static byte[] askForMx(final int payload) {
        return new WireBytes().header(0x4242, 0, 1, 0, 0, 1)
                .name(ZONE).u16(TYPE_MX).u16(CLASS_IN)
                .u8(0).u16(TYPE_OPT).u16(payload).u32(0).u16(0).toByteArray();
    }

    @Test
    public void additionalRecordsThatDontFitAreDroppedWithoutTc() throws Exception {
        // RFC 2181 section 9: TC is for when the records the client asked
        // for don't fit.  The mail server's addresses are extra help, so
        // they're left out quietly; the client can ask for them.
        byte[] raw = rawReply(askForMx(512));
        DnsMessage reply = DnsMessage.parse(raw);

        Assert.assertTrue("at most 512 bytes, got " + raw.length, raw.length <= 512);
        Assert.assertEquals("no TC", 0, reply.flags() & TC);
        Assert.assertEquals(1, reply.answers().size());
        Assert.assertEquals("only our OPT record", 1, reply.additionals().size());
        Assert.assertNotNull(optIn(reply));
    }

    @Test
    public void additionalRecordsAreSentWhenThereIsRoom() throws Exception {
        // Over TCP, where there is no limit.
        Query query = new Query(askForMx(4096));
        query.parseQueries("/127.0.0.1");
        DnsMessage reply = DnsMessage.parse(new AuthoritativeQueryHandler().handle(query, null, false));

        Assert.assertEquals(0, reply.flags() & TC);
        Assert.assertEquals("the addresses and our OPT", BIG_RRSET_SIZE + 1,
                reply.additionals().size());
    }

    @Test
    public void aReplyOfExactlyTheClientsLimitIsSentWhole() throws Exception {
        int wholeLength = rawReply(askForMx(4096)).length;

        byte[] raw = rawReply(askForMx(wholeLength));

        Assert.assertEquals(wholeLength, raw.length);
        Assert.assertEquals(0, DnsMessage.parse(raw).flags() & TC);
    }

    // ---- BADVERS ----

    @Test
    public void ednsVersionOneGetsBadvers() throws Exception {
        // RFC 6891 section 6.1.3: BADVERS (16) is extended RCODE 1 in the
        // OPT record with 0 in the header, and our OPT says version 0.
        DnsMessage reply = reply(request(RD, 1).bytes(opt(1, new byte[0])).toByteArray());

        Assert.assertEquals(0, reply.rcode());
        Assert.assertTrue(reply.answers().isEmpty());
        DnsMessage.WireRecord opt = optIn(reply);
        Assert.assertNotNull(opt);
        Assert.assertEquals("extended RCODE", 1, opt.ttl() >>> 24);
        Assert.assertEquals("version", 0, (opt.ttl() >>> 16) & 0xff);
    }
}
