package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;

/**
 * The rules of RFC 6762, one test each, with no network: MdnsResponder
 * takes a packet and its sender, and says what (if anything) to send back.
 */
public class MdnsResponderTest {
    private static final int TYPE_A = 1;
    private static final int TYPE_TXT = 16;
    private static final int TYPE_AAAA = 28;
    private static final int TYPE_ANY = 255;
    private static final int CLASS_IN = 1;
    private static final int UNICAST_RESPONSE = 0x8000; // the QU bit, in a question's class
    private static final int CACHE_FLUSH = 0x8000;      // the same bit, in a record's class

    private static final int MDNS_PORT = 5353;
    private static final String HOST = "jdnss.local";
    private static final InetAddress OUR_IPV4 = IpLiteral.parse("192.168.1.50");
    private static final InetAddress OUR_IPV6 = IpLiteral.parse("fe80::50");

    private static final InetSocketAddress NEIGHBOR =
            new InetSocketAddress(IpLiteral.parse("192.168.1.7"), MDNS_PORT);
    private static final InetSocketAddress FAR_AWAY =
            new InetSocketAddress(IpLiteral.parse("203.0.113.9"), MDNS_PORT);

    private final MdnsResponder responder = new MdnsResponder(
            HostRecords.forHost(HOST, List.of(OUR_IPV4, OUR_IPV6)),
            address -> address.getHostAddress().startsWith("192.168.1."));

    // ---- building queries ----

    /** An mDNS query: ID 0, no flags, the given questions (name, type, class). */
    private static WireBytes query(final int questions, final int knownAnswers) {
        return new WireBytes().header(0, 0, questions, knownAnswers, 0, 0);
    }

    private static byte[] ask(final String name, final int type) {
        return query(1, 0).name(name).u16(type).u16(CLASS_IN).toByteArray();
    }

    private MdnsResponder.Reply handle(final byte[] packet) {
        return responder.handle(packet, NEIGHBOR);
    }

    private static DnsMessage parse(final MdnsResponder.Reply reply) throws Exception {
        return DnsMessage.parse(reply.message());
    }

    // ---- answering ----

    @Test
    public void anAddressQuestionForOurNameIsAnsweredByMulticast() throws Exception {
        MdnsResponder.Reply reply = handle(ask(HOST, TYPE_A));

        Assert.assertNotNull(reply);
        Assert.assertTrue("sent to the group", reply.multicast());
        DnsMessage message = parse(reply);
        Assert.assertEquals(1, message.answers().size());
        Assert.assertArrayEquals(OUR_IPV4.getAddress(), message.answers().get(0).rdata());
    }

    @Test
    public void aReplyLooksTheWayRfc6762Section18Says() throws Exception {
        // ID 0, QR and AA set, RCODE 0, and no question section.
        DnsMessage message = parse(handle(ask(HOST, TYPE_A)));

        Assert.assertEquals(0, message.id());
        Assert.assertEquals(0x8400, message.flags());
        Assert.assertTrue(message.questions().isEmpty());
    }

    @Test
    public void ourRecordsCarryTheCacheFlushBit() throws Exception {
        // Our host name belongs to us alone ("unique"), so caches should
        // replace whatever they had for it (section 10.2).
        DnsMessage.WireRecord answer = parse(handle(ask(HOST, TYPE_A))).answers().get(0);

        Assert.assertEquals(CLASS_IN | CACHE_FLUSH, answer.rrclass());
    }

    @Test
    public void hostRecordsLiveTwoMinutes() throws Exception {
        // Section 10: records with a host name live 120 seconds.
        Assert.assertEquals(120, parse(handle(ask(HOST, TYPE_A))).answers().get(0).ttl());
    }

    @Test
    public void namesMatchWhateverTheirCase() throws Exception {
        Assert.assertNotNull(handle(ask("JDNSS.Local", TYPE_A)));
    }

    @Test
    public void theOtherAddressFamilyGoesInTheAdditionalSection() throws Exception {
        // Section 6.2: asked for A, we add our AAAA too, saving a query.
        DnsMessage message = parse(handle(ask(HOST, TYPE_A)));

        Assert.assertEquals(1, message.additionals().size());
        Assert.assertEquals(TYPE_AAAA, message.additionals().get(0).type());
    }

    @Test
    public void anyGetsEveryRecordForTheName() throws Exception {
        DnsMessage message = parse(handle(ask(HOST, TYPE_ANY)));

        Assert.assertEquals(2, message.answers().size());
        Assert.assertTrue("nothing left to add", message.additionals().isEmpty());
    }

    @Test
    public void severalQuestionsInOneQueryAreAllAnswered() throws Exception {
        // Unlike unicast DNS, mDNS queries often ask several questions.
        byte[] packet = query(2, 0)
                .name(HOST).u16(TYPE_A).u16(CLASS_IN)
                .name(HOST).u16(TYPE_AAAA).u16(CLASS_IN).toByteArray();

        DnsMessage message = parse(handle(packet));

        Assert.assertEquals(2, message.answers().size());
        Assert.assertTrue(message.additionals().isEmpty());
    }

    @Test
    public void theQuBitAsksForAUnicastReply() throws Exception {
        // Section 5.4: "QU" questions are answered directly to the asker.
        byte[] packet = query(1, 0).name(HOST).u16(TYPE_A).u16(CLASS_IN | UNICAST_RESPONSE)
                .toByteArray();

        MdnsResponder.Reply reply = handle(packet);

        Assert.assertFalse(reply.multicast());
        Assert.assertEquals(NEIGHBOR, reply.unicastTo());
    }

    // ---- known-answer suppression (section 7.1) ----

    /** A query for our A record that already lists it, with the given TTL. */
    private static byte[] askKnowing(final long knownTtl) {
        return query(1, 1).name(HOST).u16(TYPE_A).u16(CLASS_IN)
                .name(HOST).u16(TYPE_A).u16(CLASS_IN).u32(knownTtl)
                .u16(4).bytes(OUR_IPV4.getAddress()).toByteArray();
    }

    @Test
    public void anAnswerTheAskerAlreadyHasIsNotSent() {
        Assert.assertNull(handle(askKnowing(120)));
    }

    @Test
    public void aKnownAnswerNearlyExpiredIsSentAnyway() throws Exception {
        // Less than half its TTL left: the asker needs it refreshed.
        Assert.assertNotNull(handle(askKnowing(59)));
        Assert.assertNull(handle(askKnowing(60)));
    }

    @Test
    public void classAnyIsAnsweredButOtherClassesAreNot() {
        byte[] any = query(1, 0).name(HOST).u16(TYPE_A).u16(255).toByteArray();
        byte[] chaos = query(1, 0).name(HOST).u16(TYPE_A).u16(3).toByteArray();

        Assert.assertNotNull(handle(any));
        Assert.assertNull(handle(chaos));
    }

    @Test
    public void ifAnyQuestionWantsMulticastTheReplyIsMulticast() {
        // One multicast reply reaches the QU asker too.
        byte[] packet = query(2, 0)
                .name(HOST).u16(TYPE_A).u16(CLASS_IN | UNICAST_RESPONSE)
                .name(HOST).u16(TYPE_AAAA).u16(CLASS_IN).toByteArray();

        MdnsResponder.Reply reply = handle(packet);

        Assert.assertTrue(reply.multicast());
        Assert.assertNull(reply.unicastTo());
    }

    @Test
    public void aKnownAnswerWithDifferentDataDoesNotSuppressOurs() {
        byte[] packet = query(1, 1).name(HOST).u16(TYPE_A).u16(CLASS_IN)
                .name(HOST).u16(TYPE_A).u16(CLASS_IN).u32(120)
                .u16(4).bytes(new byte[] {10, 0, 0, 1}).toByteArray();

        Assert.assertNotNull(handle(packet));
    }

    // ---- staying silent ----

    @Test
    public void aNameThatIsntOursGetsNoReply() {
        // There are no errors in mDNS: whoever owns the name answers, and
        // everyone else stays quiet (section 6).
        Assert.assertNull(handle(ask("printer.local", TYPE_A)));
    }

    @Test
    public void aTypeWeDontHaveGetsNoReply() {
        Assert.assertNull(handle(ask(HOST, TYPE_TXT)));
    }

    @Test
    public void aQueryFromOffTheLinkIsIgnored() {
        // Section 11: mDNS is for the local link only.  Answering anyone
        // else would let mDNS be used to attack hosts across the Internet.
        Assert.assertNull(responder.handle(ask(HOST, TYPE_A), FAR_AWAY));
    }

    @Test
    public void responsesAreNotAnswered() {
        byte[] packet = new WireBytes().header(0, 0x8400, 1, 0, 0, 0)
                .name(HOST).u16(TYPE_A).u16(CLASS_IN).toByteArray();

        Assert.assertNull(handle(packet));
    }

    @Test
    public void queriesWithAnUnknownOpcodeOrAnRcodeAreIgnored() {
        // Section 18.3 and 18.11: these must be silently ignored.
        byte[] update = new WireBytes().header(0, 5 << 11, 1, 0, 0, 0)
                .name(HOST).u16(TYPE_A).u16(CLASS_IN).toByteArray();
        byte[] withRcode = new WireBytes().header(0, 1, 1, 0, 0, 0)
                .name(HOST).u16(TYPE_A).u16(CLASS_IN).toByteArray();

        Assert.assertNull(handle(update));
        Assert.assertNull(handle(withRcode));
    }

    @Test
    public void aMalformedPacketIsIgnored() {
        Assert.assertNull(handle(new byte[] {0, 0, 0, 0, 0, 1}));
    }

    // ---- legacy unicast (section 6.7) ----

    /**
     * A query from a port other than 5353 comes from a plain DNS client,
     * such as dig, that doesn't know mDNS: it expects an ordinary DNS
     * reply, sent back to the port it asked from.
     */
    private static final InetSocketAddress DIG =
            new InetSocketAddress(NEIGHBOR.getAddress(), 40000);

    private static byte[] digAsks(final String name, final int type) {
        // dig sets an ID and the RD flag.
        return new WireBytes().header(0x1234, 0x0100, 1, 0, 0, 0)
                .name(name).u16(type).u16(CLASS_IN).toByteArray();
    }

    @Test
    public void aPlainDnsClientIsAnsweredDirectly() {
        MdnsResponder.Reply reply = responder.handle(digAsks(HOST, TYPE_A), DIG);

        Assert.assertFalse("not multicast", reply.multicast());
        Assert.assertEquals(DIG, reply.unicastTo());
    }

    @Test
    public void aPlainDnsClientGetsItsIdAndQuestionBack() throws Exception {
        // Without them, an ordinary DNS client can't match the reply to its query.
        DnsMessage message = parse(responder.handle(digAsks("JDNSS.local", TYPE_A), DIG));

        Assert.assertEquals(0x1234, message.id());
        Assert.assertEquals(0x8400, message.flags());
        Assert.assertEquals(1, message.questions().size());
        Assert.assertEquals("JDNSS.local", WireNames.toText(message.questions().get(0).name()));
        Assert.assertEquals(TYPE_A, message.questions().get(0).type());
    }

    @Test
    public void aPlainDnsClientGetsShortTtlsAndNoCacheFlushBits() throws Exception {
        // Section 6.7: its cache won't hear our later multicast updates, so
        // TTLs are at most 10 seconds.  Section 10.2: it doesn't know the
        // cache-flush bit and would read it as part of the class.
        DnsMessage message = parse(responder.handle(digAsks(HOST, TYPE_A), DIG));

        Assert.assertEquals(1, message.answers().size());
        Assert.assertEquals(1, message.additionals().size());
        for (DnsMessage.WireRecord record : List.of(message.answers().get(0),
                message.additionals().get(0))) {
            Assert.assertEquals(10, record.ttl());
            Assert.assertEquals(CLASS_IN, record.rrclass());
        }
    }

    @Test
    public void aPlainDnsClientAskingForAnotherNameGetsNoReply() {
        // Still no errors: the name may belong to another host on the link.
        Assert.assertNull(responder.handle(digAsks("printer.local", TYPE_A), DIG));
    }

    @Test
    public void aPlainDnsClientOffTheLinkIsIgnored() {
        InetSocketAddress farDig = new InetSocketAddress(FAR_AWAY.getAddress(), 40000);

        Assert.assertNull(responder.handle(digAsks(HOST, TYPE_A), farDig));
    }
}
