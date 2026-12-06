package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

public class CachingResolverTest {
    private static final int TYPE_A = 1;
    private static final int TYPE_SOA = 6;
    private static final int TYPE_AAAA = 28;
    private static final int CLASS_IN = 1;
    private static final int NOERROR = 0;
    private static final int NXDOMAIN = 3;

    private static final long ONE_DAY = 86_400;
    private static final long THREE_HOURS = 3 * 3_600;

    /** A clock the test moves by hand, so no test has to sleep. */
    private final AtomicLong nowMillis = new AtomicLong(5_000_000);

    /** Stands in for the network: answers with whatever it is given, and counts the questions. */
    private static final class FakeUpstream implements Resolver {
        private DnsMessage reply;
        private UpstreamFailureException failure;
        private final List<String> asked = new ArrayList<>();

        @Override
        public DnsMessage resolve(final DnsMessage.Question question, final boolean dnssecOk,
                                  final boolean checkingDisabled) throws UpstreamFailureException {
            asked.add(WireNames.toText(question.name()) + "/" + question.type()
                    + (dnssecOk ? "/DO" : "") + (checkingDisabled ? "/CD" : ""));
            if (failure != null) {
                throw failure;
            }
            return reply;
        }
    }

    private final FakeUpstream upstream = new FakeUpstream();
    private final CachingResolver resolver = new CachingResolver(upstream, 100, nowMillis::get);

    private void advanceSeconds(final long seconds) {
        nowMillis.addAndGet(seconds * 1000);
    }

    private static byte[] name(final String text) {
        return new WireBytes().name(text).toByteArray();
    }

    private static DnsMessage.Question question(final String text, final int type) {
        return new DnsMessage.Question(name(text), type, CLASS_IN);
    }

    private static DnsMessage.WireRecord a(final String owner, final long ttl) {
        return new DnsMessage.WireRecord(name(owner), TYPE_A, CLASS_IN, ttl,
                new byte[] {(byte) 192, 0, 2, 1});
    }

    private static DnsMessage.WireRecord soa(final long ttl, final long minimum) {
        byte[] rdata = new WireBytes().name("ns.test").name("admin.test")
                .u32(1).u32(7200).u32(3600).u32(1209600).u32(minimum).toByteArray();
        return new DnsMessage.WireRecord(name("test"), TYPE_SOA, CLASS_IN, ttl, rdata);
    }

    private static DnsMessage answer(final DnsMessage.WireRecord... records) {
        return DnsMessage.response(NOERROR, List.of(records), List.of());
    }

    private DnsMessage ask(final String text, final int type) throws Exception {
        return resolver.resolve(question(text, type), false, false);
    }

    // ---- answers ----

    @Test
    public void theSameQuestionAgainIsAnsweredFromTheCache() throws Exception {
        upstream.reply = answer(a("www.test", 300));

        ask("www.test", TYPE_A);
        DnsMessage second = ask("www.test", TYPE_A);

        Assert.assertEquals("upstream asked once", 1, upstream.asked.size());
        Assert.assertEquals(1, second.answers().size());
    }

    @Test
    public void ttlsCountDownWhileTheAnswerIsCached() throws Exception {
        upstream.reply = answer(a("www.test", 300));
        ask("www.test", TYPE_A);

        advanceSeconds(100);

        Assert.assertEquals(200, ask("www.test", TYPE_A).answers().get(0).ttl());
    }

    @Test
    public void anAnswerExpiresWithItsShortestLivedRecord() throws Exception {
        upstream.reply = answer(a("www.test", 300), a("www.test", 60));
        ask("www.test", TYPE_A);

        advanceSeconds(59);
        ask("www.test", TYPE_A);
        Assert.assertEquals("still cached at 59 seconds", 1, upstream.asked.size());

        advanceSeconds(1);
        ask("www.test", TYPE_A);
        Assert.assertEquals("asked again at 60 seconds", 2, upstream.asked.size());
    }

    @Test
    public void namesMatchWhateverTheirCase() throws Exception {
        // RFC 4343: DNS names are case-insensitive.
        upstream.reply = answer(a("www.test", 300));

        ask("WWW.Test", TYPE_A);
        ask("www.test", TYPE_A);

        Assert.assertEquals(1, upstream.asked.size());
    }

    @Test
    public void typeDoAndCdEachMakeADifferentQuestion() throws Exception {
        // With DO set the answer carries signatures, so it can't be reused
        // for a client that didn't ask for them, or the other way round.
        upstream.reply = answer(a("www.test", 300));

        ask("www.test", TYPE_A);
        ask("www.test", TYPE_AAAA);
        resolver.resolve(question("www.test", TYPE_A), true, false);
        resolver.resolve(question("www.test", TYPE_A), false, true);

        Assert.assertEquals(List.of("www.test/1", "www.test/28", "www.test/1/DO",
                "www.test/1/CD"), upstream.asked);
    }

    @Test
    public void aTtlOfZeroIsNotCached() throws Exception {
        upstream.reply = answer(a("www.test", 0));

        ask("www.test", TYPE_A);
        ask("www.test", TYPE_A);

        Assert.assertEquals(2, upstream.asked.size());
    }

    @Test
    public void anAnswerIsKeptAtMostOneDay() throws Exception {
        upstream.reply = answer(a("www.test", 7 * ONE_DAY));
        ask("www.test", TYPE_A);

        advanceSeconds(ONE_DAY);
        ask("www.test", TYPE_A);

        Assert.assertEquals(2, upstream.asked.size());
    }

    // ---- negative answers (RFC 2308) ----

    @Test
    public void noSuchNameIsCachedForTheSoaMinimum() throws Exception {
        // RFC 2308 section 5: the smaller of the SOA's TTL and its MINIMUM.
        upstream.reply = DnsMessage.response(NXDOMAIN, List.of(), List.of(soa(3600, 300)));
        ask("nope.test", TYPE_A);

        advanceSeconds(299);
        DnsMessage cached = ask("nope.test", TYPE_A);
        Assert.assertEquals(1, upstream.asked.size());
        Assert.assertEquals(NXDOMAIN, cached.rcode());

        advanceSeconds(1);
        ask("nope.test", TYPE_A);
        Assert.assertEquals(2, upstream.asked.size());
    }

    @Test
    public void noSuchDataIsCachedForTheSoaTtlWhenThatIsSmaller() throws Exception {
        upstream.reply = DnsMessage.response(NOERROR, List.of(), List.of(soa(120, 3600)));
        ask("www.test", TYPE_AAAA);

        advanceSeconds(120);
        ask("www.test", TYPE_AAAA);

        Assert.assertEquals(2, upstream.asked.size());
    }

    @Test
    public void aNegativeAnswerWithoutAnSoaIsNotCached() throws Exception {
        // RFC 2308 section 5: without an SOA there is no TTL to use.
        upstream.reply = DnsMessage.response(NXDOMAIN, List.of(), List.of());

        ask("nope.test", TYPE_A);
        ask("nope.test", TYPE_A);

        Assert.assertEquals(2, upstream.asked.size());
    }

    @Test
    public void aNegativeAnswerIsKeptAtMostThreeHours() throws Exception {
        upstream.reply = DnsMessage.response(NXDOMAIN, List.of(), List.of(soa(ONE_DAY, ONE_DAY)));
        ask("nope.test", TYPE_A);

        advanceSeconds(THREE_HOURS);
        ask("nope.test", TYPE_A);

        Assert.assertEquals(2, upstream.asked.size());
    }

    @Test
    public void aCnameToANameWithNoDataIsCachedAsNegative() throws Exception {
        // The CNAME has a long TTL, but the "no data" at its target only
        // lasts for the SOA minimum.
        DnsMessage.WireRecord cname = new DnsMessage.WireRecord(name("alias.test"), 5, CLASS_IN,
                3600, name("www.test"));
        upstream.reply = DnsMessage.response(NOERROR, List.of(cname), List.of(soa(3600, 60)));
        ask("alias.test", TYPE_AAAA);

        advanceSeconds(60);
        ask("alias.test", TYPE_AAAA);

        Assert.assertEquals(2, upstream.asked.size());
    }

    // ---- failures ----

    @Test
    public void aFailureIsNotCached() throws Exception {
        // So a server that recovers is asked again at once.
        upstream.failure = new UpstreamFailureException("no answer");
        Assert.assertThrows(UpstreamFailureException.class, () -> ask("www.test", TYPE_A));

        upstream.failure = null;
        upstream.reply = answer(a("www.test", 300));

        Assert.assertEquals(1, ask("www.test", TYPE_A).answers().size());
        Assert.assertEquals(2, upstream.asked.size());
    }

    @Test
    public void aReplyThatIsNeitherAnAnswerNorANegativeIsNotCached() {
        // Resolvers return NOERROR or NXDOMAIN; anything else isn't kept.
        Assert.assertEquals(0, CachingResolver.howLongToKeep(
                DnsMessage.response(5, List.of(a("www.test", 300)), List.of())));
    }

    @Test
    public void anOptRecordsTtlFieldIsNotATime() throws Exception {
        // An OPT record's "TTL" holds EDNS flags (here 0, with DO clear),
        // which must not make the answer uncacheable.
        byte[] message = new WireBytes().header(1, 0x8180, 0, 1, 0, 1)
                .name("www.test").u16(TYPE_A).u16(CLASS_IN).u32(300).u16(4).u32(0xc0000201)
                .u8(0).u16(41).u16(1232).u32(0).u16(0).toByteArray();

        Assert.assertEquals(300, CachingResolver.howLongToKeep(DnsMessage.parse(message)));
    }

    @Test
    public void anSoaTooShortToHoldAMinimumIsNotCached() {
        DnsMessage.WireRecord broken = new DnsMessage.WireRecord(name("test"), TYPE_SOA, CLASS_IN,
                300, new byte[] {1, 2, 3});

        Assert.assertEquals(0, CachingResolver.howLongToKeep(
                DnsMessage.response(NXDOMAIN, List.of(), List.of(broken))));
    }
}
