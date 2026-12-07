package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.net.InetAddress;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

public class RecursiveQueryHandlerTest {
    private static final int TYPE_A = 1;
    private static final int TYPE_SOA = 6;
    private static final int TYPE_TXT = 16;
    private static final int TYPE_OPT = 41;
    private static final int TYPE_IXFR = 251;
    private static final int TYPE_AXFR = 252;
    private static final int TYPE_ANY = 255;
    private static final int CLASS_IN = 1;
    private static final int CLASS_CH = 3;

    private static final int NOERROR = 0;
    private static final int FORMERR = 1;
    private static final int SERVFAIL = 2;
    private static final int NXDOMAIN = 3;
    private static final int REFUSED = 5;

    private static final int RD = 0x0100;
    private static final int CD = 0x0010;

    private static final InetAddress ALLOWED = IpLiteral.parse("127.0.0.1");
    private static final InetAddress STRANGER = IpLiteral.parse("203.0.113.7");
    private static final ClientAllowList LOOPBACK_ONLY = new ClientAllowList(new String[] {"127.0.0.0/8"});

    /** A Resolver that records what it was asked and returns a scripted reply. */
    private static final class StubResolver implements Resolver {
        private final DnsMessage reply;
        private final AtomicInteger calls = new AtomicInteger();
        private volatile DnsMessage.Question lastQuestion;
        private volatile boolean lastDnssecOk;
        private volatile boolean lastCheckingDisabled;

        StubResolver(final DnsMessage reply) {
            this.reply = reply;
        }

        @Override
        public DnsMessage resolve(final DnsMessage.Question question, final boolean dnssecOk,
                                  final boolean checkingDisabled) throws UpstreamFailureException {
            calls.incrementAndGet();
            lastQuestion = question;
            lastDnssecOk = dnssecOk;
            lastCheckingDisabled = checkingDisabled;
            if (reply == null) {
                throw new UpstreamFailureException("stub failure");
            }
            return reply;
        }
    }

    // ---- message builders ------------------------------------------------------

    private static Query query(final int id, final int flags, final String name, final int type,
                               final int qclass, final byte[] opt) {
        WireBytes w = new WireBytes().header(id, flags, 1, 0, 0, opt == null ? 0 : 1)
                .name(name).u16(type).u16(qclass);
        if (opt != null) {
            w.bytes(opt);
        }
        Query query = Query.parse(w.toByteArray(), "/127.0.0.1");
        return query;
    }

    private static Query simpleQuery() {
        return query(0xabcd, RD, "www.example.com", TYPE_A, CLASS_IN, null);
    }

    private static byte[] opt(final int payload, final boolean dnssecOk) {
        return new WireBytes().u8(0).u16(TYPE_OPT).u16(payload).u16(0)
                .u16(dnssecOk ? 0x8000 : 0).u16(0).toByteArray();
    }

    private static byte[] optWithCookie(final byte[] clientCookie) {
        return new WireBytes().u8(0).u16(TYPE_OPT).u16(1232).u16(0).u16(0)
                .u16(4 + clientCookie.length).u16(10).u16(clientCookie.length)
                .bytes(clientCookie).toByteArray();
    }

    /** An upstream reply with {@code count} A records, an SOA, and an upstream OPT. */
    private static DnsMessage upstream(final int rcode, final int count) {
        WireBytes w = new WireBytes().header(0x7777, 0x8180 | rcode, 1, count, 1, 1)
                .name("www.example.com").u16(TYPE_A).u16(CLASS_IN);
        for (int i = 0; i < count; i++) {
            w.name("www.example.com").u16(TYPE_A).u16(CLASS_IN).u32(300).u16(4)
                    .u8(192).u8(0).u8(2).u8(i);
        }
        byte[] soa = new WireBytes().name("ns1.example.com").name("hostmaster.example.com")
                .u32(1).u32(2).u32(3).u32(4).u32(5).toByteArray();
        w.name("example.com").u16(TYPE_SOA).u16(CLASS_IN).u32(300).u16(soa.length).bytes(soa);
        w.bytes(opt(4096, false));
        return parse(w.toByteArray());
    }

    private static DnsMessage upstreamWithTxt(final int textLength) {
        byte[] txt = new WireBytes().u8(textLength).bytes(new byte[textLength]).toByteArray();
        WireBytes w = new WireBytes().header(1, 0x8180, 1, 1, 0, 0)
                .name("www.example.com").u16(TYPE_TXT).u16(CLASS_IN)
                .name("www.example.com").u16(TYPE_TXT).u16(CLASS_IN).u32(60)
                .u16(txt.length).bytes(txt);
        return parse(w.toByteArray());
    }

    private static DnsMessage parse(final byte[] bytes) {
        try {
            return DnsMessage.parse(bytes);
        } catch (MalformedMessageException e) {
            throw new AssertionError(e);
        }
    }

    private static RecursiveQueryHandler handler(final Resolver resolver) {
        return new RecursiveQueryHandler(LOOPBACK_ONLY, resolver, 10);
    }

    // ---- access control and request checks -----------------------------------------

    @Test
    public void refusesClientsNotOnTheAllowList() {
        StubResolver resolver = new StubResolver(upstream(NOERROR, 1));

        DnsMessage reply = parse(handler(resolver).handle(simpleQuery(), STRANGER, true));

        Assert.assertEquals(REFUSED, reply.rcode());
        Assert.assertEquals(0, reply.answers().size());
        Assert.assertEquals("must not do upstream work for strangers", 0, resolver.calls.get());
    }

    @Test
    public void refusesQueriesWithoutRecursionDesired() {
        StubResolver resolver = new StubResolver(upstream(NOERROR, 1));
        Query noRecursion = query(1, 0, "www.example.com", TYPE_A, CLASS_IN, null);

        DnsMessage reply = parse(handler(resolver).handle(noRecursion, ALLOWED, true));

        Assert.assertEquals(REFUSED, reply.rcode());
        Assert.assertEquals(0, resolver.calls.get());
    }

    @Test
    public void refusesAnyAndZoneTransfers() {
        for (int type : new int[] {TYPE_ANY, TYPE_AXFR, TYPE_IXFR}) {
            StubResolver resolver = new StubResolver(upstream(NOERROR, 1));
            Query q = query(1, RD, "example.com", type, CLASS_IN, null);

            DnsMessage reply = parse(handler(resolver).handle(q, ALLOWED, true));

            Assert.assertEquals("type " + type, REFUSED, reply.rcode());
            Assert.assertEquals(0, resolver.calls.get());
        }
    }

    @Test
    public void refusesClassesOtherThanIn() {
        StubResolver resolver = new StubResolver(upstream(NOERROR, 1));
        Query chaos = query(1, RD, "version.bind", TYPE_TXT, CLASS_CH, null);

        DnsMessage reply = parse(handler(resolver).handle(chaos, ALLOWED, true));

        Assert.assertEquals(REFUSED, reply.rcode());
        Assert.assertEquals(0, resolver.calls.get());
    }

    @Test
    public void formerrForMoreThanOneQuestion() {
        StubResolver resolver = new StubResolver(upstream(NOERROR, 1));
        byte[] bytes = new WireBytes().header(9, RD, 2, 0, 0, 0)
                .name("a.example.com").u16(TYPE_A).u16(CLASS_IN)
                .name("b.example.com").u16(TYPE_A).u16(CLASS_IN).toByteArray();
        Query twoQuestions = Query.parse(bytes, "/127.0.0.1");

        DnsMessage reply = parse(handler(resolver).handle(twoQuestions, ALLOWED, true));

        Assert.assertEquals(FORMERR, reply.rcode());
        Assert.assertEquals(9, reply.id());
        Assert.assertEquals(0, reply.questions().size());
        Assert.assertEquals(0, resolver.calls.get());
    }

    @Test
    public void formerrForMalformedRequestBytes() {
        StubResolver resolver = new StubResolver(upstream(NOERROR, 1));
        // Valid header claiming one question, but the name runs off the end.
        byte[] bytes = new WireBytes().header(0x0102, RD, 1, 0, 0, 0).u8(30).u8('x').toByteArray();
        Query broken = Query.parse(bytes, "");

        DnsMessage reply = parse(handler(resolver).handle(broken, ALLOWED, true));

        Assert.assertEquals(FORMERR, reply.rcode());
        Assert.assertEquals(0x0102, reply.id());
        Assert.assertTrue(reply.isResponse());
    }

    // ---- answers -------------------------------------------------------------------

    @Test
    public void relaysTheUpstreamAnswerWithRecursionAvailable() {
        StubResolver resolver = new StubResolver(upstream(NOERROR, 2));

        DnsMessage reply = parse(handler(resolver).handle(simpleQuery(), ALLOWED, true));

        Assert.assertEquals(0xabcd, reply.id());
        Assert.assertTrue(reply.isResponse());
        Assert.assertTrue(reply.isRecursionDesired());
        Assert.assertTrue(reply.isRecursionAvailable());
        Assert.assertFalse("we are not authoritative", reply.isAuthoritative());
        Assert.assertFalse("we do not validate DNSSEC", reply.isAuthenticatedData());
        Assert.assertEquals(NOERROR, reply.rcode());
        Assert.assertEquals("www.example.com", WireNames.toText(reply.questions().get(0).name()));
        Assert.assertEquals(2, reply.answers().size());
        Assert.assertEquals(1, reply.authorities().size());
    }

    @Test
    public void asksTheResolverTheClientsQuestion() {
        StubResolver resolver = new StubResolver(upstream(NOERROR, 1));

        handler(resolver).handle(query(1, RD, "Mixed.Example.COM", TYPE_A, CLASS_IN, null),
                ALLOWED, true);

        Assert.assertEquals("Mixed.Example.COM", WireNames.toText(resolver.lastQuestion.name()));
        Assert.assertEquals(TYPE_A, resolver.lastQuestion.type());
    }

    @Test
    public void relaysNxdomainWithItsSoa() {
        StubResolver resolver = new StubResolver(upstream(NXDOMAIN, 0));

        DnsMessage reply = parse(handler(resolver).handle(simpleQuery(), ALLOWED, true));

        Assert.assertEquals(NXDOMAIN, reply.rcode());
        Assert.assertEquals(TYPE_SOA, reply.authorities().get(0).type());
    }

    @Test
    public void servfailWhenTheResolverFails() {
        DnsMessage reply = parse(handler(new StubResolver(null))
                .handle(simpleQuery(), ALLOWED, true));

        Assert.assertEquals(SERVFAIL, reply.rcode());
        Assert.assertTrue(reply.isRecursionAvailable());
        Assert.assertEquals(1, reply.questions().size());
    }

    // ---- EDNS ----------------------------------------------------------------------

    @Test
    public void neverRelaysTheUpstreamOptRecordToAClientWithoutEdns() {
        DnsMessage reply = parse(handler(new StubResolver(upstream(NOERROR, 1)))
                .handle(simpleQuery(), ALLOWED, true));

        for (DnsMessage.WireRecord rr : reply.additionals()) {
            Assert.assertNotEquals(TYPE_OPT, rr.type());
        }
    }

    @Test
    public void addsOurOwnOptRecordForAnEdnsClient() {
        Query edns = query(1, RD, "www.example.com", TYPE_A, CLASS_IN, opt(4096, false));

        DnsMessage reply = parse(handler(new StubResolver(upstream(NOERROR, 1)))
                .handle(edns, ALLOWED, true));

        Assert.assertEquals(1, reply.additionals().size());
        DnsMessage.WireRecord opt = reply.additionals().get(0);
        Assert.assertEquals(TYPE_OPT, opt.type());
        Assert.assertEquals(1232, opt.rrclass());
        Assert.assertEquals(0, opt.rdata().length);
    }

    @Test
    public void passesDnssecOkAndCheckingDisabledToTheResolver() {
        StubResolver resolver = new StubResolver(upstream(NOERROR, 1));
        Query q = query(1, RD | CD, "www.example.com", TYPE_A, CLASS_IN, opt(1232, true));

        DnsMessage reply = parse(handler(resolver).handle(q, ALLOWED, true));

        Assert.assertTrue(resolver.lastDnssecOk);
        Assert.assertTrue(resolver.lastCheckingDisabled);
        Assert.assertTrue(reply.isCheckingDisabled());
        Assert.assertEquals("DO bit echoed", 0x8000, reply.additionals().get(0).ttl());
    }

    @Test
    public void dnssecOkIsFalseWithoutEdns() {
        StubResolver resolver = new StubResolver(upstream(NOERROR, 1));

        handler(resolver).handle(simpleQuery(), ALLOWED, true);

        Assert.assertFalse(resolver.lastDnssecOk);
        Assert.assertFalse(resolver.lastCheckingDisabled);
    }

    @Test
    public void returnsClientAndServerCookie() {
        byte[] clientCookie = {1, 2, 3, 4, 5, 6, 7, 8};
        Query q = query(1, RD, "www.example.com", TYPE_A, CLASS_IN, optWithCookie(clientCookie));

        DnsMessage reply = parse(handler(new StubResolver(upstream(NOERROR, 1)))
                .handle(q, ALLOWED, true));

        byte[] rdata = reply.additionals().get(0).rdata();
        Assert.assertEquals(4 + 16, rdata.length);
        Assert.assertEquals(10, rdata[1]);   // option code COOKIE
        Assert.assertEquals(16, rdata[3]);   // client + server cookie
        for (int i = 0; i < 8; i++) {
            Assert.assertEquals(clientCookie[i], rdata[4 + i]);
        }
    }

    @Test
    public void formerrForMalformedCookieOption() {
        byte[] tooShort = {1, 2, 3};
        StubResolver resolver = new StubResolver(upstream(NOERROR, 1));
        Query q = query(1, RD, "www.example.com", TYPE_A, CLASS_IN, optWithCookie(tooShort));

        DnsMessage reply = parse(handler(resolver).handle(q, ALLOWED, true));

        Assert.assertEquals(FORMERR, reply.rcode());
        Assert.assertEquals(0, resolver.calls.get());
    }

    // ---- size limits -------------------------------------------------------------

    @Test
    public void truncatesUdpReplyLargerThan512ForClientWithoutEdns() {
        DnsMessage reply = parse(handler(new StubResolver(upstreamWithTxt(600)))
                .handle(query(1, RD, "www.example.com", TYPE_TXT, CLASS_IN, null), ALLOWED, true));

        Assert.assertTrue(reply.isTruncated());
        Assert.assertEquals(0, reply.answers().size());
        Assert.assertEquals(1, reply.questions().size());
    }

    @Test
    public void doesNotTruncateOverTcp() {
        DnsMessage reply = parse(handler(new StubResolver(upstreamWithTxt(600)))
                .handle(query(1, RD, "www.example.com", TYPE_TXT, CLASS_IN, null), ALLOWED, false));

        Assert.assertFalse(reply.isTruncated());
        Assert.assertEquals(1, reply.answers().size());
    }

    @Test
    public void ednsClientGetsMoreThan512BytesOverUdp() {
        Query q = query(1, RD, "www.example.com", TYPE_TXT, CLASS_IN, opt(4096, false));

        DnsMessage reply = parse(handler(new StubResolver(upstreamWithTxt(600)))
                .handle(q, ALLOWED, true));

        Assert.assertFalse(reply.isTruncated());
        Assert.assertEquals(1, reply.answers().size());
    }

    @Test
    public void udpRepliesAreCappedAt1232EvenIfTheClientOffersMore() {
        // five 256-byte TXT records: about 1400 bytes
        Query q = query(1, RD, "www.example.com", TYPE_TXT, CLASS_IN, opt(4096, false));

        DnsMessage reply = parse(handler(new StubResolver(upstreamWithTxtRecords(255, 5)))
                .handle(q, ALLOWED, true));

        Assert.assertTrue(reply.isTruncated());
        Assert.assertEquals(0, reply.answers().size());
        Assert.assertEquals("truncated reply still carries the OPT record",
                1, reply.additionals().size());
    }

    @Test
    public void ednsPayloadBelow512IsTreatedAs512() {
        Query q = query(1, RD, "www.example.com", TYPE_TXT, CLASS_IN, opt(100, false));

        DnsMessage reply = parse(handler(new StubResolver(upstreamWithTxt(300)))
                .handle(q, ALLOWED, true));

        Assert.assertFalse(reply.isTruncated());
    }

    private static DnsMessage upstreamWithTxtRecords(final int textLength, final int records) {
        WireBytes w = new WireBytes().header(1, 0x8180, 1, records, 0, 0)
                .name("www.example.com").u16(TYPE_TXT).u16(CLASS_IN);
        for (int i = 0; i < records; i++) {
            byte[] txt = new WireBytes().u8(textLength).bytes(new byte[textLength]).toByteArray();
            w.name("www.example.com").u16(TYPE_TXT).u16(CLASS_IN).u32(60)
                    .u16(txt.length).bytes(txt);
        }
        return parse(w.toByteArray());
    }

    // ---- concurrency limit -------------------------------------------------------------

    @Test(timeout = 10000)
    public void servfailImmediatelyWhenTooManyLookupsAreInFlight() throws Exception {
        CountDownLatch insideResolver = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        DnsMessage answer = upstream(NOERROR, 1);
        Resolver slow = (question, dnssecOk, checkingDisabled) -> {
            insideResolver.countDown();
            awaitQuietly(release);
            return answer;
        };
        RecursiveQueryHandler oneAtATime = new RecursiveQueryHandler(LOOPBACK_ONLY, slow, 1);

        CompletableFuture<byte[]> first = CompletableFuture.supplyAsync(
                () -> oneAtATime.handle(simpleQuery(), ALLOWED, true));
        insideResolver.await();

        DnsMessage second = parse(oneAtATime.handle(simpleQuery(), ALLOWED, true));
        Assert.assertEquals(SERVFAIL, second.rcode());

        release.countDown();
        Assert.assertEquals(NOERROR, parse(first.get()).rcode());
    }

    @Test
    public void slotIsReturnedAfterAFailure() {
        AtomicInteger calls = new AtomicInteger();
        DnsMessage answer = upstream(NOERROR, 1);
        Resolver failsOnce = (question, dnssecOk, checkingDisabled) -> {
            if (calls.incrementAndGet() == 1) {
                throw new UpstreamFailureException("first call fails");
            }
            return answer;
        };
        RecursiveQueryHandler oneAtATime = new RecursiveQueryHandler(LOOPBACK_ONLY, failsOnce, 1);

        Assert.assertEquals(SERVFAIL, parse(oneAtATime.handle(simpleQuery(), ALLOWED, true)).rcode());
        Assert.assertEquals(NOERROR, parse(oneAtATime.handle(simpleQuery(), ALLOWED, true)).rcode());
    }

    @Test
    public void slotIsReturnedAfterAnUnexpectedException() {
        AtomicInteger calls = new AtomicInteger();
        DnsMessage answer = upstream(NOERROR, 1);
        Resolver blowsUpOnce = (question, dnssecOk, checkingDisabled) -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("bug");
            }
            return answer;
        };
        RecursiveQueryHandler oneAtATime = new RecursiveQueryHandler(LOOPBACK_ONLY, blowsUpOnce, 1);

        try (CapturedLog log = CapturedLog.start()) {
            Assert.assertEquals(SERVFAIL, parse(oneAtATime.handle(simpleQuery(), ALLOWED, true)).rcode());
            Assert.assertTrue(log.hasError("Unexpected error resolving"));
        }
        Assert.assertEquals(NOERROR, parse(oneAtATime.handle(simpleQuery(), ALLOWED, true)).rcode());
    }

    @Test(expected = IllegalArgumentException.class)
    public void needsAPositiveConcurrencyLimit() {
        new RecursiveQueryHandler(LOOPBACK_ONLY, new StubResolver(null), 0);
    }

    private static void awaitQuietly(final CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    public void ednsVersionOneGetsBadversWithoutAskingUpstream() throws Exception {
        byte[] versionOne = new WireBytes().u8(0).u16(TYPE_OPT).u16(1232).u8(0).u8(1).u16(0)
                .u16(0).toByteArray();
        StubResolver resolver = new StubResolver(upstream(NOERROR, 1));
        RecursiveQueryHandler handler = new RecursiveQueryHandler(LOOPBACK_ONLY, resolver, 10);

        DnsMessage reply = DnsMessage.parse(handler.handle(
                query(0x1111, RD, "www.example.com", TYPE_A, CLASS_IN, versionOne), ALLOWED, true));

        Assert.assertEquals(0, reply.rcode());
        DnsMessage.WireRecord opt = reply.additionals().get(reply.additionals().size() - 1);
        Assert.assertEquals(TYPE_OPT, opt.type());
        Assert.assertEquals("extended RCODE 1 = BADVERS", 1, opt.ttl() >>> 24);
        Assert.assertEquals(0, resolver.calls.get());
    }

    @Test
    public void notifyGetsNotImplemented() throws Exception {
        StubResolver resolver = new StubResolver(upstream(NOERROR, 1));
        RecursiveQueryHandler handler = new RecursiveQueryHandler(LOOPBACK_ONLY, resolver, 10);

        DnsMessage reply = DnsMessage.parse(handler.handle(
                query(0x1111, 4 << 11, "www.example.com", TYPE_A, CLASS_IN, null), ALLOWED, true));

        Assert.assertEquals(4, reply.rcode()); // NOTIMP
        Assert.assertEquals(0, resolver.calls.get());
    }

    @Test
    public void malformedCookieGetsFormerrWithoutEchoingTheCookie() throws Exception {
        // 12 bytes is neither a client cookie (8) nor client + server (16 to 40).
        // Sending it back makes the reply itself malformed, and dig drops it.
        byte[] twelveBytes = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12};
        RecursiveQueryHandler handler = new RecursiveQueryHandler(LOOPBACK_ONLY,
                new StubResolver(upstream(NOERROR, 1)), 10);

        DnsMessage reply = DnsMessage.parse(handler.handle(query(0x2222, RD, "www.example.com",
                TYPE_A, CLASS_IN, optWithCookie(twelveBytes)), ALLOWED, true));

        Assert.assertEquals(FORMERR, reply.rcode());
        DnsMessage.WireRecord opt = reply.additionals().get(reply.additionals().size() - 1);
        Assert.assertEquals(TYPE_OPT, opt.type());
        Assert.assertEquals("no options, so no cookie", 0, opt.rdata().length);
    }
}
