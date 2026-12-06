package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * IterativeResolver against a fake Internet.  Each fake server is a
 * function from the query it receives to its reply, so every test spells
 * out exactly what each server says.
 *
 * Addresses are from the documentation ranges (RFC 5737): the "good"
 * servers are in 198.51.100.0/24 and anything an attacker supplies is in
 * 203.0.113.0/24.
 */
public class IterativeResolverTest {
    private static final int TYPE_A = 1;
    private static final int TYPE_NS = 2;
    private static final int TYPE_CNAME = 5;
    private static final int TYPE_SOA = 6;
    private static final int TYPE_AAAA = 28;
    private static final int TYPE_DS = 43;
    private static final int TYPE_RRSIG = 46;
    private static final int TYPE_NSEC = 47;
    private static final int CLASS_IN = 1;
    private static final int NOERROR = 0;
    private static final int NXDOMAIN = 3;
    private static final int REFUSED = 5;

    private static final String ROOT = "198.51.100.1";
    private static final String COM = "198.51.100.2";
    private static final String EXAMPLE_COM = "198.51.100.3";
    private static final String NET = "198.51.100.4";
    private static final String EXAMPLE_NET = "198.51.100.5";

    /** A fake network: unknown servers, and servers that return null, time out. */
    private static final class FakeNetwork implements UpstreamTransport {
        private final Map<InetSocketAddress, Function<DnsMessage, byte[]>> servers = new HashMap<>();
        private final List<String> asked = new ArrayList<>();
        private final List<DnsMessage> queries = new ArrayList<>();

        FakeNetwork server(final String ip, final Function<DnsMessage, byte[]> behavior) {
            servers.put(address(ip), behavior);
            return this;
        }

        @Override
        public byte[] exchangeUdp(final byte[] query, final InetSocketAddress server,
                                  final Predicate<byte[]> isExpectedReply) throws IOException {
            asked.add(server.getAddress().getHostAddress());
            DnsMessage parsed;
            try {
                parsed = DnsMessage.parse(query);
            } catch (MalformedMessageException e) {
                throw new IllegalStateException(e);
            }
            queries.add(parsed);

            Function<DnsMessage, byte[]> behavior = servers.get(server);
            byte[] reply = behavior == null ? null : behavior.apply(parsed);
            if (reply == null || !isExpectedReply.test(reply)) {
                throw new SocketTimeoutException("fake timeout");
            }
            return reply;
        }

        @Override
        public byte[] exchangeTcp(final byte[] query, final InetSocketAddress server)
                throws IOException {
            throw new IOException("no TCP in this fake network");
        }
    }

    private static InetSocketAddress address(final String ip) {
        return new InetSocketAddress(IpLiteral.parse(ip), 53);
    }

    private static IterativeResolver resolverFor(final FakeNetwork network) {
        // Identity order: servers are tried in the order listed, so tests are repeatable.
        return new IterativeResolver(List.of(address(ROOT)), new UpstreamQuery(network),
                servers -> servers);
    }

    /** As above, with a clock the test moves by hand. */
    private static IterativeResolver resolverFor(final FakeNetwork network,
                                                 final java.util.function.LongSupplier nowMillis) {
        return new IterativeResolver(List.of(address(ROOT)), new UpstreamQuery(network),
                servers -> servers, nowMillis);
    }

    private static DnsMessage.Question question(final String name, final int type) {
        return new DnsMessage.Question(WireBytes.name(name, true), type, CLASS_IN);
    }

    private static String qname(final DnsMessage query) {
        return WireNames.toText(query.questions().get(0).name());
    }

    // ---- building replies ----

    private static byte[] rr(final String owner, final int type, final byte[] rdata) {
        return rr(owner, type, rdata, 300);
    }

    private static byte[] rr(final String owner, final int type, final byte[] rdata,
                             final long ttl) {
        return new WireBytes().name(owner).u16(type).u16(CLASS_IN).u32(ttl)
                .u16(rdata.length).bytes(rdata).toByteArray();
    }

    private static byte[] a(final String owner, final String ip) {
        return rr(owner, TYPE_A, IpLiteral.parse(ip).getAddress());
    }

    private static byte[] ns(final String zone, final String server) {
        return rr(zone, TYPE_NS, WireBytes.name(server, true));
    }

    private static byte[] cname(final String owner, final String target) {
        return rr(owner, TYPE_CNAME, WireBytes.name(target, true));
    }

    private static byte[] soa(final String zone) {
        byte[] rdata = new WireBytes().name("ns." + zone).name("admin." + zone)
                .u32(1).u32(3600).u32(600).u32(86400).u32(300).toByteArray();
        return rr(zone, TYPE_SOA, rdata);
    }

    private static byte[] rrsig(final String owner) {
        return rr(owner, TYPE_RRSIG, new byte[] {0, 1, 2, 3});
    }

    private static byte[][] records(final byte[]... records) {
        return records;
    }

    private static final byte[][] NONE = {};

    private static byte[] reply(final DnsMessage query, final boolean authoritative,
                                final int rcode, final byte[][] answers,
                                final byte[][] authority, final byte[][] additional) {
        int flags = 0x8000 | (authoritative ? 0x0400 : 0) | rcode;
        WireBytes w = new WireBytes()
                .header(query.id(), flags, 1, answers.length, authority.length, additional.length)
                .bytes(query.questions().get(0).toBytes());
        for (byte[][] section : new byte[][][] {answers, authority, additional}) {
            for (byte[] record : section) {
                w.bytes(record);
            }
        }
        return w.toByteArray();
    }

    private static byte[] answer(final DnsMessage query, final byte[]... answers) {
        return reply(query, true, NOERROR, answers, NONE, NONE);
    }

    /** A referral to {@code zone}, served by {@code server}, with glue if glueIp isn't null. */
    private static byte[] referral(final DnsMessage query, final String zone, final String server,
                                   final String glueIp) {
        byte[][] glue = glueIp == null ? NONE : records(a(server, glueIp));
        return reply(query, false, NOERROR, NONE, records(ns(zone, server)), glue);
    }

    /** The root and com servers of a small, well-behaved Internet. */
    private static FakeNetwork internet() {
        return new FakeNetwork()
                .server(ROOT, q -> qname(q).endsWith("net")
                        ? referral(q, "net", "a.nic.net", NET)
                        : referral(q, "com", "a.nic.com", COM))
                .server(COM, q -> referral(q, "example.com", "ns.example.com", EXAMPLE_COM))
                .server(NET, q -> referral(q, "example.net", "ns.example.net", EXAMPLE_NET));
    }

    // ---- the tests ----

    @Test
    public void followsReferralsFromTheRootToTheAnswer() throws Exception {
        FakeNetwork network = internet()
                .server(EXAMPLE_COM, q -> answer(q, a("www.example.com", "192.0.2.80")));

        DnsMessage result = resolverFor(network).resolve(question("www.example.com", TYPE_A),
                false, false);

        Assert.assertEquals(NOERROR, result.rcode());
        Assert.assertEquals(1, result.answers().size());
        Assert.assertArrayEquals(IpLiteral.parse("192.0.2.80").getAddress(),
                result.answers().get(0).rdata());
        Assert.assertEquals(List.of(ROOT, COM, EXAMPLE_COM), network.asked);
    }

    @Test
    public void asksAuthoritativeServersWithoutRecursionDesired() throws Exception {
        FakeNetwork network = internet()
                .server(EXAMPLE_COM, q -> answer(q, a("www.example.com", "192.0.2.80")));

        resolverFor(network).resolve(question("www.example.com", TYPE_A), false, false);

        for (DnsMessage query : network.queries) {
            Assert.assertFalse(query.isRecursionDesired());
        }
    }

    @Test
    public void nxdomainComesBackWithTheZonesSoa() throws Exception {
        FakeNetwork network = internet().server(EXAMPLE_COM,
                q -> reply(q, true, NXDOMAIN, NONE, records(soa("example.com")), NONE));

        DnsMessage result = resolverFor(network).resolve(question("nope.example.com", TYPE_A),
                false, false);

        Assert.assertEquals(NXDOMAIN, result.rcode());
        Assert.assertTrue(result.answers().isEmpty());
        Assert.assertEquals(TYPE_SOA, result.authorities().get(0).type());
    }

    @Test
    public void noDataComesBackWithTheZonesSoa() throws Exception {
        FakeNetwork network = internet().server(EXAMPLE_COM,
                q -> reply(q, true, NOERROR, NONE, records(soa("example.com")), NONE));

        DnsMessage result = resolverFor(network).resolve(question("www.example.com", TYPE_A),
                false, false);

        Assert.assertEquals(NOERROR, result.rcode());
        Assert.assertTrue(result.answers().isEmpty());
        Assert.assertEquals(1, result.authorities().size());
    }

    @Test
    public void soaFromOutsideTheServersZoneIsDropped() throws Exception {
        // example.com's server has no say over the com zone's SOA.
        FakeNetwork network = internet().server(EXAMPLE_COM,
                q -> reply(q, true, NXDOMAIN, NONE, records(soa("com")), NONE));

        DnsMessage result = resolverFor(network).resolve(question("nope.example.com", TYPE_A),
                false, false);

        Assert.assertEquals(NXDOMAIN, result.rcode());
        Assert.assertTrue(result.authorities().isEmpty());
    }

    @Test
    public void followsACnameWithinTheSameReplyWhenTheTargetIsInZone() throws Exception {
        FakeNetwork network = internet().server(EXAMPLE_COM, q -> answer(q,
                cname("www.example.com", "web.example.com"), a("web.example.com", "192.0.2.81")));

        DnsMessage result = resolverFor(network).resolve(question("www.example.com", TYPE_A),
                false, false);

        Assert.assertEquals(2, result.answers().size());
        Assert.assertEquals(TYPE_CNAME, result.answers().get(0).type());
        Assert.assertEquals(TYPE_A, result.answers().get(1).type());
        Assert.assertEquals(3, network.asked.size());
    }

    @Test
    public void followsACnameIntoAnotherZoneFromTheRoot() throws Exception {
        // example.com's server also offers an A record for the target in
        // example.net.  It has no authority there, so it must be ignored and
        // the target looked up properly.
        FakeNetwork network = internet()
                .server(EXAMPLE_COM, q -> answer(q, cname("www.example.com", "cdn.example.net"),
                        a("cdn.example.net", "203.0.113.66")))
                .server(EXAMPLE_NET, q -> answer(q, a("cdn.example.net", "192.0.2.82")));

        DnsMessage result = resolverFor(network).resolve(question("www.example.com", TYPE_A),
                false, false);

        Assert.assertEquals(2, result.answers().size());
        Assert.assertArrayEquals(IpLiteral.parse("192.0.2.82").getAddress(),
                result.answers().get(1).rdata());
        Assert.assertEquals(List.of(ROOT, COM, EXAMPLE_COM, ROOT, NET, EXAMPLE_NET), network.asked);
    }

    @Test
    public void cnameQuestionsGetTheCnameItself() throws Exception {
        FakeNetwork network = internet()
                .server(EXAMPLE_COM, q -> answer(q, cname("www.example.com", "cdn.example.net")));

        DnsMessage result = resolverFor(network).resolve(question("www.example.com", TYPE_CNAME),
                false, false);

        Assert.assertEquals(1, result.answers().size());
        Assert.assertEquals(3, network.asked.size()); // no chase
    }

    @Test(expected = UpstreamFailureException.class)
    public void cnameLoopsAreCutOff() throws Exception {
        FakeNetwork network = internet().server(EXAMPLE_COM, q -> answer(q,
                cname("a.example.com", "b.example.com"), cname("b.example.com", "a.example.com")));

        resolverFor(network).resolve(question("a.example.com", TYPE_A), false, false);
    }

    @Test
    public void answerRecordsForOtherNamesAreDropped() throws Exception {
        FakeNetwork network = internet().server(EXAMPLE_COM, q -> answer(q,
                a("www.example.com", "192.0.2.80"), a("bank.example.com", "203.0.113.66")));

        DnsMessage result = resolverFor(network).resolve(question("www.example.com", TYPE_A),
                false, false);

        Assert.assertEquals(1, result.answers().size());
    }

    @Test
    public void signaturesArePassedOnOnlyWhenTheClientAskedForDnssec() throws Exception {
        FakeNetwork network = internet().server(EXAMPLE_COM, q -> answer(q,
                a("www.example.com", "192.0.2.80"), rrsig("www.example.com")));
        DnsMessage.Question q = question("www.example.com", TYPE_A);

        Assert.assertEquals(2, resolverFor(network).resolve(q, true, false).answers().size());
        Assert.assertEquals(1, resolverFor(network).resolve(q, false, false).answers().size());
    }

    @Test
    public void outOfBailiwickGlueIsIgnoredAndTheServerLookedUp() throws Exception {
        // com's server names ns.example.net for example.com and offers an
        // address for it.  com has no authority over example.net, so that
        // address (an attacker's) must not be used.
        FakeNetwork network = internet()
                .server(COM, q -> referral(q, "example.com", "ns.example.net", "203.0.113.66"))
                .server(EXAMPLE_NET, q -> "ns.example.net".equals(qname(q))
                        ? answer(q, a("ns.example.net", EXAMPLE_COM))
                        : null)
                .server(EXAMPLE_COM, q -> answer(q, a("www.example.com", "192.0.2.80")));

        DnsMessage result = resolverFor(network).resolve(question("www.example.com", TYPE_A),
                false, false);

        Assert.assertEquals(1, result.answers().size());
        Assert.assertFalse(network.asked.contains("203.0.113.66"));
        Assert.assertEquals(List.of(ROOT, COM, ROOT, NET, EXAMPLE_NET, EXAMPLE_COM), network.asked);
    }

    @Test(expected = UpstreamFailureException.class)
    public void referralsSidewaysAreRejected() throws Exception {
        // Asked about www.example.com, com's server "refers" to org instead.
        FakeNetwork network = internet()
                .server(COM, q -> referral(q, "org", "ns.org", "203.0.113.66"));

        try {
            resolverFor(network).resolve(question("www.example.com", TYPE_A), false, false);
        } finally {
            Assert.assertFalse(network.asked.contains("203.0.113.66"));
        }
    }

    @Test(expected = UpstreamFailureException.class)
    public void referralsToASiblingZoneAreRejected() throws Exception {
        // Asked about www.example.com, com's server refers to bank.com, with
        // glue: the classic setup for poisoning bank.com.
        FakeNetwork network = internet()
                .server(COM, q -> referral(q, "bank.com", "ns.bank.com", "203.0.113.66"));

        try {
            resolverFor(network).resolve(question("www.example.com", TYPE_A), false, false);
        } finally {
            Assert.assertFalse(network.asked.contains("203.0.113.66"));
        }
    }

    @Test(expected = UpstreamFailureException.class)
    public void referralsUpwardAreRejected() throws Exception {
        // A referral back to the root would loop forever if followed.
        FakeNetwork network = internet()
                .server(COM, q -> referral(q, ".", "a.nic.com", COM));

        resolverFor(network).resolve(question("www.example.com", TYPE_A), false, false);
    }

    @Test
    public void referralsToTheSameZoneAreRejected() {
        // com's server refers to com again: following it would loop.
        FakeNetwork network = internet()
                .server(COM, q -> referral(q, "com", "a.nic.com", COM));

        Assert.assertThrows(UpstreamFailureException.class, () ->
                resolverFor(network).resolve(question("www.example.com", TYPE_A), false, false));
        Assert.assertEquals(List.of(ROOT, COM), network.asked);
    }

    @Test
    public void nonAuthoritativeAnswersAreNotBelieved() throws Exception {
        // The first example.com server answers without AA (it is lame);
        // the second one is the real thing.
        String second = "198.51.100.33";
        FakeNetwork network = internet()
                .server(COM, q -> reply(q, false, NOERROR, NONE,
                        records(ns("example.com", "ns1.example.com"), ns("example.com", "ns2.example.com")),
                        records(a("ns1.example.com", EXAMPLE_COM), a("ns2.example.com", second))))
                .server(EXAMPLE_COM, q -> reply(q, false, NOERROR,
                        records(a("www.example.com", "203.0.113.66")), NONE, NONE))
                .server(second, q -> answer(q, a("www.example.com", "192.0.2.80")));

        DnsMessage result = resolverFor(network).resolve(question("www.example.com", TYPE_A),
                false, false);

        Assert.assertArrayEquals(IpLiteral.parse("192.0.2.80").getAddress(),
                result.answers().get(0).rdata());
    }

    @Test
    public void triesTheNextServerAfterATimeoutOrRefusal() throws Exception {
        String refuses = "198.51.100.31";
        String silent = "198.51.100.32";
        FakeNetwork network = internet()
                .server(COM, q -> reply(q, false, NOERROR, NONE,
                        records(ns("example.com", "ns1.example.com"), ns("example.com", "ns2.example.com"),
                                ns("example.com", "ns3.example.com")),
                        records(a("ns1.example.com", refuses), a("ns2.example.com", silent),
                                a("ns3.example.com", EXAMPLE_COM))))
                .server(refuses, q -> reply(q, false, REFUSED, NONE, NONE, NONE))
                .server(EXAMPLE_COM, q -> answer(q, a("www.example.com", "192.0.2.80")));

        DnsMessage result = resolverFor(network).resolve(question("www.example.com", TYPE_A),
                false, false);

        Assert.assertEquals(1, result.answers().size());
        Assert.assertEquals(List.of(ROOT, COM, refuses, silent, EXAMPLE_COM), network.asked);
    }

    @Test
    public void gluelessDelegationLoopsStopWithinTheQueryBudget() {
        // example.com's server is ns.example.net and example.net's is
        // ns.example.com, with no glue either way: each lookup needs the
        // other.  This must fail, not recurse forever.
        FakeNetwork network = internet()
                .server(COM, q -> referral(q, "example.com", "ns.example.net", null))
                .server(NET, q -> referral(q, "example.net", "ns.example.com", null));

        Assert.assertThrows(UpstreamFailureException.class, () ->
                resolverFor(network).resolve(question("www.example.com", TYPE_A), false, false));
        // The nested server lookups stop at MAX_DEPTH, before the query
        // budget runs out: without the depth limit, the loop would only
        // stop when every one of the MAX_QUERIES had been sent.
        Assert.assertTrue("sent " + network.asked.size(),
                network.asked.size() < IterativeResolver.MAX_QUERIES);
    }

    @Test
    public void manySilentServersCannotExceedTheQueryBudget() {
        // A delegation to 40 servers, all with good glue, none answering.
        FakeNetwork network = internet().server(COM, q -> {
            byte[][] servers = new byte[40][];
            byte[][] glue = new byte[40][];
            for (int i = 0; i < servers.length; i++) {
                servers[i] = ns("example.com", "ns" + i + ".example.com");
                glue[i] = a("ns" + i + ".example.com", "198.51.100." + (100 + i));
            }
            return reply(q, false, NOERROR, NONE, servers, glue);
        });

        Assert.assertThrows(UpstreamFailureException.class, () ->
                resolverFor(network).resolve(question("www.example.com", TYPE_A), false, false));
        Assert.assertEquals(IterativeResolver.MAX_QUERIES, network.asked.size());
    }

    @Test
    public void manyGluelessServersCannotExceedTheQueryBudget() {
        // NXNSAttack: a referral listing many name servers with no glue tries
        // to make the resolver send a flood of lookups for their addresses.
        FakeNetwork network = internet().server(COM, q -> {
            if (!qname(q).endsWith("example.com")) {
                return null;
            }
            byte[][] servers = new byte[50][];
            for (int i = 0; i < servers.length; i++) {
                servers[i] = ns("example.com", "ns" + i + ".victim.net");
            }
            return reply(q, false, NOERROR, NONE, servers, NONE);
        });

        Assert.assertThrows(UpstreamFailureException.class, () ->
                resolverFor(network).resolve(question("www.example.com", TYPE_A), false, false));
        Assert.assertTrue(network.asked.size() <= IterativeResolver.MAX_QUERIES);
    }

    @Test(expected = UpstreamFailureException.class)
    public void failsWhenNoRootServerAnswers() throws Exception {
        resolverFor(new FakeNetwork()).resolve(question("www.example.com", TYPE_A), false, false);
    }

    @Test
    public void builtInRootHintsAreTheThirteenRootServers() {
        Assert.assertEquals(13, RootHints.SERVERS.size());
        Assert.assertTrue(RootHints.SERVERS.contains(address("198.41.0.4"))); // a.root-servers.net
        for (InetSocketAddress server : RootHints.SERVERS) {
            Assert.assertEquals(53, server.getPort());
        }
    }

    @Test
    public void questionsForTheRootZoneItselfWork() throws Exception {
        FakeNetwork network = new FakeNetwork()
                .server(ROOT, q -> answer(q, ns(".", "a.root-servers.net")));

        DnsMessage result = resolverFor(network).resolve(question(".", TYPE_NS), false, false);

        Assert.assertEquals(1, result.answers().size());
    }

    @Test
    public void dnssecProofsComeBackOnlyWhenTheClientAskedForThem() throws Exception {
        FakeNetwork network = internet().server(EXAMPLE_COM, q -> reply(q, true, NXDOMAIN, NONE,
                records(soa("example.com"), rr("example.com", TYPE_NSEC, new byte[] {0}),
                        rrsig("example.com")), NONE));
        DnsMessage.Question q = question("nope.example.com", TYPE_A);

        Assert.assertEquals(3, resolverFor(network).resolve(q, true, false).authorities().size());
        Assert.assertEquals(1, resolverFor(network).resolve(q, false, false).authorities().size());
    }

    @Test
    public void referralsMayCarryDsRecordsAndAaaaGlue() throws Exception {
        // Real referrals often include DS records (DNSSEC) and IPv6 glue;
        // neither gets in the way, and the IPv6 address is not used.
        FakeNetwork network = internet()
                .server(COM, q -> reply(q, false, NOERROR, NONE,
                        records(ns("example.com", "ns.example.com"),
                                rr("example.com", TYPE_DS, new byte[] {1, 2, 3, 4})),
                        records(rr("ns.example.com", TYPE_AAAA, new byte[16]),
                                a("ns.example.com", EXAMPLE_COM))))
                .server(EXAMPLE_COM, q -> answer(q, a("www.example.com", "192.0.2.80")));

        DnsMessage result = resolverFor(network).resolve(question("www.example.com", TYPE_A),
                false, false);

        Assert.assertEquals(1, result.answers().size());
        Assert.assertEquals(List.of(ROOT, COM, EXAMPLE_COM), network.asked);
    }

    @Test
    public void nsRecordsForAnotherZoneInAReferralAreIgnored() throws Exception {
        // Alongside the real referral, com's server slips in NS records for
        // bank.com pointing at an attacker.  Only example.com's are used.
        FakeNetwork network = internet()
                .server(COM, q -> reply(q, false, NOERROR, NONE,
                        records(ns("example.com", "ns.example.com"), ns("bank.com", "ns.evil.com")),
                        records(a("ns.example.com", EXAMPLE_COM), a("ns.evil.com", "203.0.113.66"))))
                .server(EXAMPLE_COM, q -> answer(q, a("www.example.com", "192.0.2.80")));

        resolverFor(network).resolve(question("www.example.com", TYPE_A), false, false);

        Assert.assertEquals(List.of(ROOT, COM, EXAMPLE_COM), network.asked);
    }

    @Test
    public void theRealResolverStartsAtARandomRootServer() {
        // No fake servers: every root "times out", so all thirteen get asked.
        FakeNetwork network = new FakeNetwork();

        Assert.assertThrows(UpstreamFailureException.class, () -> new IterativeResolver(network)
                .resolve(question("www.example.com", TYPE_A), false, false));

        List<String> roots = new ArrayList<>();
        for (InetSocketAddress root : RootHints.SERVERS) {
            roots.add(root.getAddress().getHostAddress());
        }
        Assert.assertEquals(new java.util.HashSet<>(roots), new java.util.HashSet<>(network.asked));
        Assert.assertEquals(13, network.asked.size());
    }

    // ---- the delegation cache ----

    @Test
    public void aSecondQuestionInAKnownZoneGoesStraightToItsServers() throws Exception {
        FakeNetwork network = internet().server(EXAMPLE_COM,
                q -> answer(q, a(qname(q), "192.0.2.80")));
        IterativeResolver resolver = resolverFor(network);

        resolver.resolve(question("www.example.com", TYPE_A), false, false);
        resolver.resolve(question("mail.example.com", TYPE_A), false, false);

        Assert.assertEquals(List.of(ROOT, COM, EXAMPLE_COM, EXAMPLE_COM), network.asked);
    }

    @Test
    public void aKnownZoneIsUsedOnlyForNamesInsideIt() throws Exception {
        FakeNetwork network = internet()
                .server(EXAMPLE_COM, q -> answer(q, a(qname(q), "192.0.2.80")))
                .server(EXAMPLE_NET, q -> answer(q, a(qname(q), "192.0.2.81")));
        IterativeResolver resolver = resolverFor(network);
        resolver.resolve(question("www.example.com", TYPE_A), false, false);
        network.asked.clear();

        resolver.resolve(question("www.example.net", TYPE_A), false, false);

        Assert.assertEquals(List.of(ROOT, NET, EXAMPLE_NET), network.asked);
    }

    @Test
    public void aDelegationIsForgottenWhenItsShortestTtlRunsOut() throws Exception {
        // The NS record lasts 300 seconds but its glue only 30, and the
        // delegation can't outlive the addresses it uses.
        java.util.concurrent.atomic.AtomicLong now = new java.util.concurrent.atomic.AtomicLong();
        FakeNetwork network = internet()
                .server(COM, q -> reply(q, false, NOERROR, NONE,
                        records(rr("example.com", TYPE_NS, WireBytes.name("ns.example.com", true), 300)),
                        records(rr("ns.example.com", TYPE_A,
                                IpLiteral.parse(EXAMPLE_COM).getAddress(), 30))))
                .server(EXAMPLE_COM, q -> answer(q, a(qname(q), "192.0.2.80")));
        IterativeResolver resolver = resolverFor(network, now::get);
        resolver.resolve(question("www.example.com", TYPE_A), false, false);

        now.addAndGet(29_000);
        network.asked.clear();
        resolver.resolve(question("www.example.com", TYPE_A), false, false);
        Assert.assertEquals("still known at 29 seconds", List.of(EXAMPLE_COM), network.asked);

        now.addAndGet(1_000);
        network.asked.clear();
        resolver.resolve(question("www.example.com", TYPE_A), false, false);
        // com's servers are still known (that referral lasts 300 seconds).
        Assert.assertEquals("forgotten at 30", List.of(COM, EXAMPLE_COM), network.asked);
    }

    @Test
    public void whenAKnownZonesServersStopAnsweringItStartsAgainAtTheRoot() throws Exception {
        // example.com has moved to a new server since we cached its old one.
        String newServer = "198.51.100.33";
        boolean[] moved = {false};
        FakeNetwork network = internet()
                .server(COM, q -> moved[0]
                        ? referral(q, "example.com", "ns2.example.com", newServer)
                        : referral(q, "example.com", "ns.example.com", EXAMPLE_COM))
                .server(EXAMPLE_COM, q -> moved[0] ? null : answer(q, a(qname(q), "192.0.2.80")))
                .server(newServer, q -> answer(q, a(qname(q), "192.0.2.90")));
        IterativeResolver resolver = resolverFor(network);
        resolver.resolve(question("www.example.com", TYPE_A), false, false);

        moved[0] = true;
        network.asked.clear();
        DnsMessage result = resolver.resolve(question("www.example.com", TYPE_A), false, false);

        Assert.assertArrayEquals(IpLiteral.parse("192.0.2.90").getAddress(),
                result.answers().get(0).rdata());
        Assert.assertEquals(List.of(EXAMPLE_COM, ROOT, COM, newServer), network.asked);
    }

    @Test
    public void aDsQuestionGoesToTheParentZoneEvenWhenTheChildIsKnown() throws Exception {
        // DS records for example.com live in com, not in example.com, so
        // knowing example.com's servers must not send the question there.
        FakeNetwork network = internet()
                .server(COM, q -> q.questions().get(0).type() == TYPE_DS
                        ? answer(q, rr("example.com", TYPE_DS, new byte[] {1, 2, 3, 4}))
                        : referral(q, "example.com", "ns.example.com", EXAMPLE_COM))
                .server(EXAMPLE_COM, q -> answer(q, a(qname(q), "192.0.2.80")));
        IterativeResolver resolver = resolverFor(network);
        resolver.resolve(question("www.example.com", TYPE_A), false, false);
        network.asked.clear();

        DnsMessage result = resolver.resolve(question("example.com", TYPE_DS), false, false);

        Assert.assertEquals(1, result.answers().size());
        Assert.assertEquals(List.of(COM), network.asked);
    }
}
