package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;

/**
 * What answers a query, by the rules of RFC 6762, one test each.  When
 * and how answers are sent is MdnsOutboxTest's subject.
 */
public class MdnsResponderTest {
    private static final int TYPE_A = 1;
    private static final int TYPE_PTR = 12;
    private static final int TYPE_TXT = 16;
    private static final int TYPE_AAAA = 28;
    private static final int TYPE_SRV = 33;
    private static final int TYPE_NSEC = 47;
    private static final int TYPE_ANY = 255;
    private static final int CLASS_IN = 1;
    private static final int UNICAST_RESPONSE = 0x8000; // the QU bit, in a question's class
    private static final int CACHE_FLUSH = 0x8000;      // the same bit, in a record's class
    private static final int TC = 0x0200;

    private static final String HOST = "jdnss.local";
    private static final InetAddress OUR_IPV4 = IpLiteral.parse("192.168.1.50");
    private static final InetAddress OUR_IPV6 = IpLiteral.parse("fe80::50");
    private static final InetSocketAddress NEIGHBOR =
            new InetSocketAddress(IpLiteral.parse("192.168.1.7"), MdnsResponder.MDNS_PORT);

    private final MdnsResponder responder =
            new MdnsResponder(MdnsRecords.forHost(HOST, List.of(OUR_IPV4, OUR_IPV6), null));
    private final MdnsResponder ipv4Only =
            new MdnsResponder(MdnsRecords.forHost(HOST, List.of(OUR_IPV4), null));

    private static final String SERVICE_TYPE = "_http._tcp.local";
    private static final String INSTANCE = "Lab Web._http._tcp.local";
    private final MdnsResponder withService = new MdnsResponder(MdnsRecords.forHost(HOST,
            List.of(OUR_IPV4), new DnssdService("Lab Web", "_http._tcp", 8080, List.of("path=/"))));

    // ---- building queries ----

    /** An mDNS query header: ID 0, the given flags and counts. */
    private static WireBytes query(final int flags, final int questions, final int knownAnswers) {
        return new WireBytes().header(0, flags, questions, knownAnswers, 0, 0);
    }

    private static DnsMessage ask(final String name, final int type) throws Exception {
        return DnsMessage.parse(query(0, 1, 0).name(name).u16(type).u16(CLASS_IN).toByteArray());
    }

    private MdnsResponder.Answer answer(final DnsMessage query) {
        return responder.answer(query, NEIGHBOR);
    }

    // ---- answering ----

    @Test
    public void anAddressQuestionForOurNameIsAnswered() throws Exception {
        MdnsResponder.Answer answer = answer(ask(HOST, TYPE_A));

        Assert.assertEquals(1, answer.answers().size());
        Assert.assertArrayEquals(OUR_IPV4.getAddress(), answer.answers().get(0).rdata());
        Assert.assertEquals(NEIGHBOR, answer.asker());
    }

    @Test
    public void ourRecordsCarryTheCacheFlushBit() throws Exception {
        // Our host name belongs to us alone ("unique"), so caches should
        // replace whatever they had for it (section 10.2).
        DnsMessage.WireRecord record = answer(ask(HOST, TYPE_A)).answers().get(0);

        Assert.assertEquals(CLASS_IN | CACHE_FLUSH, record.rrclass());
    }

    @Test
    public void hostRecordsLiveTwoMinutes() throws Exception {
        // Section 10: records with a host name live 120 seconds.
        Assert.assertEquals(120, answer(ask(HOST, TYPE_A)).answers().get(0).ttl());
    }

    @Test
    public void namesMatchWhateverTheirCase() throws Exception {
        Assert.assertNotNull(answer(ask("JDNSS.Local", TYPE_A)));
    }

    @Test
    public void theOtherAddressFamilyGoesInTheAdditionalSection() throws Exception {
        // Section 6.2: asked for A, we add our AAAA too, saving a query.
        List<DnsMessage.WireRecord> additionals = answer(ask(HOST, TYPE_A)).additionals();

        Assert.assertEquals(1, additionals.size());
        Assert.assertEquals(TYPE_AAAA, additionals.get(0).type());
    }

    @Test
    public void anyGetsEveryRecordForTheName() throws Exception {
        MdnsResponder.Answer answer = answer(ask(HOST, TYPE_ANY));

        Assert.assertEquals(2, answer.answers().size());
        Assert.assertTrue("nothing left to add", answer.additionals().isEmpty());
    }

    @Test
    public void severalQuestionsInOneQueryAreAllAnswered() throws Exception {
        // Unlike unicast DNS, mDNS queries often ask several questions.
        DnsMessage query = DnsMessage.parse(query(0, 2, 0)
                .name(HOST).u16(TYPE_A).u16(CLASS_IN)
                .name(HOST).u16(TYPE_AAAA).u16(CLASS_IN).toByteArray());

        MdnsResponder.Answer answer = answer(query);

        Assert.assertEquals(2, answer.answers().size());
        Assert.assertTrue(answer.additionals().isEmpty());
    }

    @Test
    public void classAnyIsAnsweredButOtherClassesAreNot() throws Exception {
        DnsMessage any = DnsMessage.parse(query(0, 1, 0).name(HOST).u16(TYPE_A).u16(255)
                .toByteArray());
        DnsMessage chaos = DnsMessage.parse(query(0, 1, 0).name(HOST).u16(TYPE_A).u16(3)
                .toByteArray());

        Assert.assertNotNull(answer(any));
        Assert.assertNull(answer(chaos));
    }

    @Test
    public void aNameThatIsntOursGetsNoAnswer() throws Exception {
        // There are no errors in mDNS: whoever owns the name answers, and
        // everyone else stays quiet (section 6).
        Assert.assertNull(answer(ask("printer.local", TYPE_A)));
    }

    // ---- negative answers (sections 6.1 and 6.2) ----

    @Test
    public void aTypeOurNameDoesntHaveGetsAnNsecRecord() throws Exception {
        // Section 6.1: we own the name for every type, so we can say for
        // certain that there is no TXT record, instead of leaving the asker
        // to wait, ask again and give up.
        MdnsResponder.Answer answer = answer(ask(HOST, TYPE_TXT));

        Assert.assertEquals(1, answer.answers().size());
        DnsMessage.WireRecord nsec = answer.answers().get(0);
        Assert.assertEquals(TYPE_NSEC, nsec.type());
        Assert.assertEquals(CLASS_IN | CACHE_FLUSH, nsec.rrclass());
        Assert.assertEquals("the same TTL the record would have had", 120, nsec.ttl());
    }

    @Test
    public void theNsecRecordListsTheTypesWeHave() throws Exception {
        // Section 6.1's restricted form: the "next name" is our own name,
        // then block 0 with a bit for A (1) and AAAA (28), and not for NSEC.
        byte[] rdata = answer(ask(HOST, TYPE_TXT)).answers().get(0).rdata();

        byte[] expected = new WireBytes().name(HOST)
                .u8(0).u8(4).bytes(new byte[] {0x40, 0, 0, 0x08}).toByteArray();
        Assert.assertArrayEquals(expected, rdata);
    }

    @Test
    public void withoutIpv6AnAaaaQuestionGetsAnNsecRecord() throws Exception {
        MdnsResponder.Answer answer = ipv4Only.answer(ask(HOST, TYPE_AAAA), NEIGHBOR);

        Assert.assertEquals(TYPE_NSEC, answer.answers().get(0).type());
        Assert.assertTrue(answer.additionals().isEmpty());
    }

    @Test
    public void withoutIpv6AnAddressAnswerSaysSoInTheAdditionalSection() throws Exception {
        // Section 6.2: so the asker knows not to wait for an AAAA record.
        MdnsResponder.Answer answer = ipv4Only.answer(ask(HOST, TYPE_A), NEIGHBOR);

        Assert.assertEquals(1, answer.additionals().size());
        Assert.assertEquals(TYPE_NSEC, answer.additionals().get(0).type());
    }

    @Test
    public void aKnownNsecRecordIsNotSentAgain() throws Exception {
        byte[] nsecData = answer(ask(HOST, TYPE_TXT)).answers().get(0).rdata();
        DnsMessage query = DnsMessage.parse(query(0, 1, 1).name(HOST).u16(TYPE_TXT).u16(CLASS_IN)
                .name(HOST).u16(TYPE_NSEC).u16(CLASS_IN).u32(120)
                .u16(nsecData.length).bytes(nsecData).toByteArray());

        Assert.assertNull(answer(query));
    }

    @Test
    public void aKnownNsecRecordWithACompressedNameIsRecognized() throws Exception {
        // Section 6.1: other mDNS hosts compress the NSEC's "next name"
        // into a two-byte pointer to the owner name.
        DnsMessage query = DnsMessage.parse(query(0, 1, 1).name(HOST).u16(TYPE_TXT).u16(CLASS_IN)
                .pointer(12).u16(TYPE_NSEC).u16(CLASS_IN).u32(120)
                .u16(2 + 6).pointer(12).u8(0).u8(4).bytes(new byte[] {0x40, 0, 0, 0x08})
                .toByteArray());

        Assert.assertNull(answer(query));
    }

    // ---- known-answer suppression (section 7.1) ----

    /** A query for our A record that already lists it, with the given TTL. */
    private static DnsMessage askKnowing(final long knownTtl) throws Exception {
        return DnsMessage.parse(query(0, 1, 1).name(HOST).u16(TYPE_A).u16(CLASS_IN)
                .name(HOST).u16(TYPE_A).u16(CLASS_IN).u32(knownTtl)
                .u16(4).bytes(OUR_IPV4.getAddress()).toByteArray());
    }

    @Test
    public void anAnswerTheAskerAlreadyHasIsNotSent() throws Exception {
        Assert.assertNull(answer(askKnowing(120)));
    }

    @Test
    public void aKnownAnswerNearlyExpiredIsSentAnyway() throws Exception {
        // Less than half its TTL left: the asker needs it refreshed.
        Assert.assertNotNull(answer(askKnowing(59)));
        Assert.assertNull(answer(askKnowing(60)));
    }

    @Test
    public void aKnownAnswerWithDifferentDataDoesNotSuppressOurs() throws Exception {
        DnsMessage query = DnsMessage.parse(query(0, 1, 1).name(HOST).u16(TYPE_A).u16(CLASS_IN)
                .name(HOST).u16(TYPE_A).u16(CLASS_IN).u32(120)
                .u16(4).bytes(new byte[] {10, 0, 0, 1}).toByteArray());

        Assert.assertNotNull(answer(query));
    }

    // ---- timing and unicast (sections 5.4, 6, 6.3, 7.2 and 8.1) ----

    @Test
    public void oneQuestionIsAnsweredAtOnce() throws Exception {
        Assert.assertEquals(MdnsResponder.Timing.NOW, answer(ask(HOST, TYPE_A)).timing());
    }

    @Test
    public void severalQuestionsMeanAShortDelay() throws Exception {
        DnsMessage query = DnsMessage.parse(query(0, 2, 0)
                .name(HOST).u16(TYPE_A).u16(CLASS_IN)
                .name("printer.local").u16(TYPE_A).u16(CLASS_IN).toByteArray());

        Assert.assertEquals(MdnsResponder.Timing.SHORT_DELAY, answer(query).timing());
    }

    @Test
    public void moreKnownAnswersComingMeansALongDelay() throws Exception {
        DnsMessage query = DnsMessage.parse(query(TC, 1, 0).name(HOST).u16(TYPE_A).u16(CLASS_IN)
                .toByteArray());

        Assert.assertEquals(MdnsResponder.Timing.LONG_DELAY, answer(query).timing());
    }

    @Test
    public void aProbeForOurNameIsAnsweredInDefense() throws Exception {
        // Section 8.2: a probe proposes records for the name in its authority section.
        DnsMessage probe = DnsMessage.parse(new WireBytes().header(0, 0, 1, 0, 1, 0)
                .name(HOST).u16(TYPE_ANY).u16(CLASS_IN | UNICAST_RESPONSE)
                .name(HOST).u16(TYPE_A).u16(CLASS_IN).u32(120).u16(4)
                .bytes(new byte[] {10, 9, 9, 9}).toByteArray());

        MdnsResponder.Answer answer = answer(probe);

        Assert.assertEquals(MdnsResponder.Timing.DEFEND, answer.timing());
        Assert.assertTrue(answer.unicastRequested());
    }

    @Test
    public void theQuBitOnEveryQuestionRequestsUnicast() throws Exception {
        DnsMessage qu = DnsMessage.parse(query(0, 1, 0).name(HOST).u16(TYPE_A)
                .u16(CLASS_IN | UNICAST_RESPONSE).toByteArray());
        DnsMessage mixed = DnsMessage.parse(query(0, 2, 0)
                .name(HOST).u16(TYPE_A).u16(CLASS_IN | UNICAST_RESPONSE)
                .name(HOST).u16(TYPE_AAAA).u16(CLASS_IN).toByteArray());

        Assert.assertTrue(answer(qu).unicastRequested());
        Assert.assertFalse("one multicast reply reaches the QU asker too",
                answer(mixed).unicastRequested());
    }

    // ---- legacy unicast (section 6.7) ----

    private static DnsMessage digAsks(final String name, final int type) throws Exception {
        // dig sets an ID and the RD flag.
        return DnsMessage.parse(new WireBytes().header(0x1234, 0x0100, 1, 0, 0, 0)
                .name(name).u16(type).u16(CLASS_IN).toByteArray());
    }

    @Test
    public void aPlainDnsClientGetsItsIdAndQuestionBack() throws Exception {
        // Without them, an ordinary DNS client can't match the reply to its query.
        DnsMessage message = DnsMessage.parse(
                responder.legacyReply(digAsks("JDNSS.local", TYPE_A)));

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
        DnsMessage message = DnsMessage.parse(responder.legacyReply(digAsks(HOST, TYPE_A)));

        Assert.assertEquals(1, message.answers().size());
        Assert.assertEquals(1, message.additionals().size());
        for (DnsMessage.WireRecord record : List.of(message.answers().get(0),
                message.additionals().get(0))) {
            Assert.assertEquals(10, record.ttl());
            Assert.assertEquals(CLASS_IN, record.rrclass());
        }
    }

    @Test
    public void aPlainDnsClientAskingForAnotherNameGetsNoReply() throws Exception {
        // Still no errors: the name may belong to another host on the link.
        Assert.assertNull(responder.legacyReply(digAsks("printer.local", TYPE_A)));
    }

    // ---- services (RFC 6763) ----

    private static List<Integer> typesOf(final List<DnsMessage.WireRecord> records) {
        List<Integer> types = new java.util.ArrayList<>();
        for (DnsMessage.WireRecord record : records) {
            types.add(record.type());
        }
        return types;
    }

    @Test
    public void browsingFindsOurInstance() throws Exception {
        // RFC 6763 section 4.1: "which _http._tcp services are there?"
        MdnsResponder.Answer answer = withService.answer(ask(SERVICE_TYPE, TYPE_PTR), NEIGHBOR);

        Assert.assertEquals(List.of(TYPE_PTR), typesOf(answer.answers()));
        Assert.assertEquals(INSTANCE.replace(" ", "\\032"),
                WireNames.toText(answer.answers().get(0).rdata()));
    }

    @Test
    public void aBrowseAnswerBringsEverythingNeededToConnect() throws Exception {
        // RFC 6763 section 12.1: SRV, TXT and the host's addresses, plus an
        // NSEC saying we have no IPv6 address.
        MdnsResponder.Answer answer = withService.answer(ask(SERVICE_TYPE, TYPE_PTR), NEIGHBOR);

        Assert.assertEquals(List.of(TYPE_SRV, TYPE_TXT, TYPE_A, TYPE_NSEC),
                typesOf(answer.additionals()));
    }

    @Test
    public void aBrowseAnswerWaitsForOtherHostsToAnswerToo() throws Exception {
        // Section 6: a shared record may be answered by many hosts at once.
        MdnsResponder.Answer answer = withService.answer(ask(SERVICE_TYPE, TYPE_PTR), NEIGHBOR);

        Assert.assertEquals(MdnsResponder.Timing.SHORT_DELAY, answer.timing());
    }

    @Test
    public void browsePointersAreSharedSoCarryNoCacheFlushBit() throws Exception {
        MdnsResponder.Answer answer = withService.answer(ask(SERVICE_TYPE, TYPE_PTR), NEIGHBOR);

        Assert.assertEquals(CLASS_IN, answer.answers().get(0).rrclass());
    }

    @Test
    public void anSrvAnswerBringsTheHostsAddresses() throws Exception {
        // RFC 6763 section 12.2.
        MdnsResponder.Answer answer = withService.answer(ask(INSTANCE, TYPE_SRV), NEIGHBOR);

        Assert.assertEquals(List.of(TYPE_SRV), typesOf(answer.answers()));
        Assert.assertEquals(List.of(TYPE_A, TYPE_NSEC), typesOf(answer.additionals()));
        Assert.assertEquals(MdnsResponder.Timing.NOW, answer.timing());
    }

    @Test
    public void aTxtAnswerBringsNothingExtra() throws Exception {
        MdnsResponder.Answer answer = withService.answer(ask(INSTANCE, TYPE_TXT), NEIGHBOR);

        Assert.assertEquals(List.of(TYPE_TXT), typesOf(answer.answers()));
        Assert.assertTrue(answer.additionals().isEmpty());
    }

    @Test
    public void aMissingTypeOnOurInstanceGetsItsNsec() throws Exception {
        MdnsResponder.Answer answer = withService.answer(ask(INSTANCE, TYPE_A), NEIGHBOR);

        Assert.assertEquals(List.of(TYPE_NSEC), typesOf(answer.answers()));
        Assert.assertEquals(INSTANCE.replace(" ", "\\032"),
                WireNames.toText(answer.answers().get(0).name()));
    }

    @Test
    public void aMissingTypeOnASharedNameGetsSilence() throws Exception {
        // Another host may have a TXT record at _http._tcp.local; we can't
        // say there is none.
        Assert.assertNull(withService.answer(ask(SERVICE_TYPE, TYPE_TXT), NEIGHBOR));
    }

    @Test
    public void theServiceTypesCanBeListed() throws Exception {
        // RFC 6763 section 9: "what types of service are there?"
        MdnsResponder.Answer answer =
                withService.answer(ask("_services._dns-sd._udp.local", TYPE_PTR), NEIGHBOR);

        Assert.assertEquals("_http._tcp.local", WireNames.toText(answer.answers().get(0).rdata()));
        Assert.assertTrue(answer.additionals().isEmpty());
    }

    @Test
    public void aProbeForOurInstanceIsDefendedAtOnce() throws Exception {
        DnsMessage probe = DnsMessage.parse(new WireBytes().header(0, 0, 1, 0, 1, 0)
                .name(INSTANCE).u16(TYPE_ANY).u16(CLASS_IN | UNICAST_RESPONSE)
                .name(INSTANCE).u16(TYPE_TXT).u16(CLASS_IN).u32(120).u16(1).u8(0)
                .toByteArray());

        Assert.assertEquals(MdnsResponder.Timing.DEFEND, withService.answer(probe, NEIGHBOR).timing());
    }
}
