package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

public class ForwarderTest {
    private static final int TYPE_A = 1;
    private static final int TYPE_OPT = 41;
    private static final int CLASS_IN = 1;
    private static final int NOERROR = 0;
    private static final int SERVFAIL = 2;
    private static final int NXDOMAIN = 3;
    private static final int REFUSED = 5;

    private static final InetSocketAddress FIRST = new InetSocketAddress(IpLiteral.parse("192.0.2.1"), 53);
    private static final InetSocketAddress SECOND = new InetSocketAddress(IpLiteral.parse("192.0.2.2"), 53);

    private static final DnsMessage.Question QUESTION =
            new DnsMessage.Question(WireBytes.name("www.example.com", true), TYPE_A, CLASS_IN);

    /** One reply the fake server will offer, built from the query it received. */
    private interface Script extends Function<byte[], byte[]> {
    }

    /**
     * A fake network.  For each server it has a list of UDP replies; like the
     * real transport it returns the first one the predicate accepts and
     * "times out" if none is accepted.
     */
    private static final class FakeTransport implements UpstreamTransport {
        private final java.util.Map<InetSocketAddress, List<Script>> udpReplies = new java.util.HashMap<>();
        private final java.util.Map<InetSocketAddress, Script> tcpReplies = new java.util.HashMap<>();
        private final List<byte[]> udpQueries = new ArrayList<>();
        private final List<InetSocketAddress> udpServersAsked = new ArrayList<>();
        private final List<byte[]> tcpQueries = new ArrayList<>();

        FakeTransport udp(final InetSocketAddress server, final Script... replies) {
            udpReplies.put(server, List.of(replies));
            return this;
        }

        FakeTransport tcp(final InetSocketAddress server, final Script reply) {
            tcpReplies.put(server, reply);
            return this;
        }

        @Override
        public byte[] exchangeUdp(final byte[] query, final InetSocketAddress server,
                                  final Predicate<byte[]> isExpectedReply) throws IOException {
            udpQueries.add(query);
            udpServersAsked.add(server);
            for (Script script : udpReplies.getOrDefault(server, List.of())) {
                byte[] reply = script.apply(query);
                if (isExpectedReply.test(reply)) {
                    return reply;
                }
            }
            throw new SocketTimeoutException("fake timeout");
        }

        @Override
        public byte[] exchangeTcp(final byte[] query, final InetSocketAddress server)
                throws IOException {
            tcpQueries.add(query);
            Script script = tcpReplies.get(server);
            if (script == null) {
                throw new IOException("fake connection refused");
            }
            return script.apply(query);
        }
    }

    // ---- reply builders ----------------------------------------------------

    private static Script answer(final int rcode) {
        return query -> reply(query, idOf(query), 0x8180 | rcode, "www.example.com", true);
    }

    private static Script truncated() {
        return query -> reply(query, idOf(query), 0x8380, "www.example.com", false);
    }

    private static Script withId(final int id) {
        return query -> reply(query, id, 0x8180, "www.example.com", true);
    }

    private static Script forName(final String name) {
        return query -> reply(query, idOf(query), 0x8180, name, true);
    }

    private static Script notAResponse() {
        return query -> reply(query, idOf(query), 0x0100, "www.example.com", true);
    }

    private static Script garbage() {
        return query -> new byte[] {1, 2, 3};
    }

    private static byte[] reply(final byte[] query, final int id, final int flags,
                                final String name, final boolean withAnswer) {
        WireBytes w = new WireBytes().header(id, flags, 1, withAnswer ? 1 : 0, 0, 0)
                .name(name).u16(TYPE_A).u16(CLASS_IN);
        if (withAnswer) {
            w.name(name).u16(TYPE_A).u16(CLASS_IN).u32(300).u16(4).u8(192).u8(0).u8(2).u8(80);
        }
        return w.toByteArray();
    }

    private static int idOf(final byte[] message) {
        return ((message[0] & 0xff) << 8) | (message[1] & 0xff);
    }

    private static DnsMessage parse(final byte[] bytes) {
        try {
            return DnsMessage.parse(bytes);
        } catch (MalformedMessageException e) {
            throw new AssertionError(e);
        }
    }

    // ---- tests -----------------------------------------------------------------

    @Test
    public void returnsTheUpstreamAnswer() throws Exception {
        FakeTransport network = new FakeTransport().udp(FIRST, answer(NOERROR));

        DnsMessage result = new Forwarder(List.of(FIRST), network).resolve(QUESTION, false, false);

        Assert.assertEquals(NOERROR, result.rcode());
        Assert.assertEquals(1, result.answers().size());
    }

    @Test
    public void sendsRecursionDesiredQueryWithOurQuestionAndEdns() throws Exception {
        FakeTransport network = new FakeTransport().udp(FIRST, answer(NOERROR));

        new Forwarder(List.of(FIRST), network).resolve(QUESTION, false, false);

        DnsMessage sent = parse(network.udpQueries.get(0));
        Assert.assertFalse(sent.isResponse());
        Assert.assertTrue(sent.isRecursionDesired());
        Assert.assertFalse(sent.isCheckingDisabled());
        Assert.assertEquals(1, sent.questions().size());
        Assert.assertArrayEquals(QUESTION.name(), sent.questions().get(0).name());
        Assert.assertEquals(TYPE_A, sent.questions().get(0).type());

        DnsMessage.WireRecord opt = sent.additionals().get(0);
        Assert.assertEquals(TYPE_OPT, opt.type());
        Assert.assertEquals(1232, opt.rrclass());   // our UDP payload size
        Assert.assertEquals(0, opt.ttl());           // DO bit clear
    }

    @Test
    public void passesDnssecOkAndCheckingDisabledUpstream() throws Exception {
        FakeTransport network = new FakeTransport().udp(FIRST, answer(NOERROR));

        new Forwarder(List.of(FIRST), network).resolve(QUESTION, true, true);

        DnsMessage sent = parse(network.udpQueries.get(0));
        Assert.assertTrue(sent.isCheckingDisabled());
        Assert.assertEquals(0x8000, sent.additionals().get(0).ttl()); // DO bit
    }

    @Test
    public void usesTheIdFromTheIdSource() throws Exception {
        FakeTransport network = new FakeTransport().udp(FIRST, answer(NOERROR));

        new Forwarder(List.of(FIRST), network, () -> 0x4242).resolve(QUESTION, false, false);

        Assert.assertEquals(0x4242, idOf(network.udpQueries.get(0)));
    }

    @Test
    public void defaultIdsVary() throws Exception {
        FakeTransport network = new FakeTransport().udp(FIRST, answer(NOERROR));
        Forwarder forwarder = new Forwarder(List.of(FIRST), network);

        java.util.Set<Integer> ids = new java.util.HashSet<>();
        for (int i = 0; i < 20; i++) {
            forwarder.resolve(QUESTION, false, false);
            ids.add(idOf(network.udpQueries.get(i)));
        }

        Assert.assertTrue("expected random IDs, got " + ids, ids.size() > 15);
    }

    @Test
    public void ignoresReplyWithWrongId() throws Exception {
        FakeTransport network = new FakeTransport().udp(FIRST, withId(0x1111), answer(NOERROR));

        DnsMessage result = new Forwarder(List.of(FIRST), network, () -> 0x2222)
                .resolve(QUESTION, false, false);

        Assert.assertEquals(0x2222, result.id());
    }

    @Test
    public void ignoresReplyForADifferentName() throws Exception {
        FakeTransport network = new FakeTransport()
                .udp(FIRST, forName("evil.example.net"), answer(NOERROR));

        DnsMessage result = new Forwarder(List.of(FIRST), network).resolve(QUESTION, false, false);

        Assert.assertEquals("www.example.com",
                WireNames.toText(result.questions().get(0).name()));
    }

    @Test
    public void acceptsReplyWhoseNameDiffersOnlyInCase() throws Exception {
        FakeTransport network = new FakeTransport().udp(FIRST, forName("WWW.Example.COM"));

        DnsMessage result = new Forwarder(List.of(FIRST), network).resolve(QUESTION, false, false);

        Assert.assertEquals(NOERROR, result.rcode());
    }

    @Test
    public void ignoresMessagesThatAreNotResponsesOrNotDns() throws Exception {
        FakeTransport network = new FakeTransport()
                .udp(FIRST, notAResponse(), garbage(), answer(NOERROR));

        DnsMessage result = new Forwarder(List.of(FIRST), network).resolve(QUESTION, false, false);

        Assert.assertTrue(result.isResponse());
    }

    @Test
    public void retriesOverTcpWhenUdpReplyIsTruncated() throws Exception {
        FakeTransport network = new FakeTransport()
                .udp(FIRST, truncated())
                .tcp(FIRST, answer(NOERROR));

        DnsMessage result = new Forwarder(List.of(FIRST), network).resolve(QUESTION, false, false);

        Assert.assertFalse(result.isTruncated());
        Assert.assertEquals(1, result.answers().size());
        Assert.assertArrayEquals("TCP retry should resend the same query",
                network.udpQueries.get(0), network.tcpQueries.get(0));
    }

    @Test
    public void mismatchedTcpReplyMovesOnToNextServer() throws Exception {
        FakeTransport network = new FakeTransport()
                .udp(FIRST, truncated())
                .tcp(FIRST, withId(0x9999))
                .udp(SECOND, answer(NOERROR));

        DnsMessage result = new Forwarder(List.of(FIRST, SECOND), network, () -> 0x1234)
                .resolve(QUESTION, false, false);

        Assert.assertEquals(0x1234, result.id());
        Assert.assertEquals(List.of(FIRST, SECOND), network.udpServersAsked);
    }

    @Test
    public void triesNextServerAfterServfailRefusedOrTimeout() throws Exception {
        InetSocketAddress third = new InetSocketAddress(IpLiteral.parse("192.0.2.3"), 53);
        InetSocketAddress fourth = new InetSocketAddress(IpLiteral.parse("192.0.2.4"), 53);
        FakeTransport network = new FakeTransport()
                .udp(FIRST, answer(SERVFAIL))
                .udp(SECOND, answer(REFUSED))
                // third never answers
                .udp(fourth, answer(NOERROR));

        DnsMessage result = new Forwarder(List.of(FIRST, SECOND, third, fourth), network)
                .resolve(QUESTION, false, false);

        Assert.assertEquals(NOERROR, result.rcode());
        Assert.assertEquals(List.of(FIRST, SECOND, third, fourth), network.udpServersAsked);
    }

    @Test
    public void nxdomainIsAFinalAnswer() throws Exception {
        FakeTransport network = new FakeTransport()
                .udp(FIRST, answer(NXDOMAIN))
                .udp(SECOND, answer(NOERROR));

        DnsMessage result = new Forwarder(List.of(FIRST, SECOND), network)
                .resolve(QUESTION, false, false);

        Assert.assertEquals(NXDOMAIN, result.rcode());
        Assert.assertEquals(List.of(FIRST), network.udpServersAsked);
    }

    @Test
    public void failsWhenNoServerGivesAUsableAnswer() {
        FakeTransport network = new FakeTransport().udp(FIRST, answer(SERVFAIL));

        Assert.assertThrows(UpstreamFailureException.class, () ->
                new Forwarder(List.of(FIRST, SECOND), network).resolve(QUESTION, false, false));
    }

    @Test(expected = IllegalArgumentException.class)
    public void needsAtLeastOneServer() {
        new Forwarder(List.of(), new FakeTransport());
    }

    @Test
    public void parsesServerWithDefaultPort() {
        Assert.assertEquals(new InetSocketAddress(IpLiteral.parse("9.9.9.9"), 53),
                Forwarder.parseServer("9.9.9.9"));
    }

    @Test
    public void parsesServerWithPort() {
        Assert.assertEquals(new InetSocketAddress(IpLiteral.parse("2620:fe::fe"), 5353),
                Forwarder.parseServer("2620:fe::fe@5353"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsServerHostname() {
        Forwarder.parseServer("dns.quad9.net");
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsServerPortZero() {
        Forwarder.parseServer("9.9.9.9@0");
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsServerPortTooLarge() {
        Forwarder.parseServer("9.9.9.9@65536");
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsServerNonNumericPort() {
        Forwarder.parseServer("9.9.9.9@domain");
    }
}
