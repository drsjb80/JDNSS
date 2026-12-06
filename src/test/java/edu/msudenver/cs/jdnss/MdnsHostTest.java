package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;

/**
 * Probing, announcing, conflicts and goodbyes (RFC 6762 sections 8, 9 and
 * 10.1), run on a clock the test moves by hand, so no test sleeps.
 */
public class MdnsHostTest {
    private static final int TYPE_A = 1;
    private static final int TYPE_TXT = 16;
    private static final int TYPE_ANY = 255;
    private static final int CLASS_IN = 1;
    private static final int QU = 0x8000;
    private static final int CACHE_FLUSH = 0x8000;

    private static final InetAddress OUR_ADDRESS = IpLiteral.parse("192.168.1.50");
    private static final InetSocketAddress NEIGHBOR =
            new InetSocketAddress(IpLiteral.parse("192.168.1.7"), MdnsResponder.MDNS_PORT);
    private static final InetSocketAddress FAR_AWAY =
            new InetSocketAddress(IpLiteral.parse("203.0.113.9"), MdnsResponder.MDNS_PORT);

    private final FakeMdnsTimer timer = new FakeMdnsTimer();
    private final FakeMdnsLink link = new FakeMdnsLink();
    private final List<String> told = new ArrayList<>();
    // "Random" numbers are always 0, so probe times are exact.
    private final MdnsHost host = new MdnsHost("jdnss.local", List.of(OUR_ADDRESS),
            address -> address.getHostAddress().startsWith("192.168.1."),
            link, timer, bound -> 0, told::add);

    // ---- helpers ----

    private static DnsMessage parse(final byte[] message) throws Exception {
        return DnsMessage.parse(message);
    }

    private DnsMessage lastMulticast() throws Exception {
        return parse(link.multicasts.get(link.multicasts.size() - 1));
    }

    private void receive(final byte[] packet) {
        host.receive(new MdnsLink.Received(packet, NEIGHBOR));
    }

    /** Another host's response: one record, with the given type and data. */
    private static byte[] responseFor(final String name, final int type, final byte[] rdata) {
        return new WireBytes().header(0, 0x8400, 0, 1, 0, 0)
                .name(name).u16(type).u16(CLASS_IN | CACHE_FLUSH).u32(120)
                .u16(rdata.length).bytes(rdata).toByteArray();
    }

    /** Another host's probe for name, proposing the address given. */
    private static byte[] probeFor(final String name, final byte[] address) {
        return new WireBytes().header(0, 0, 1, 0, 1, 0)
                .name(name).u16(TYPE_ANY).u16(CLASS_IN | QU)
                .name(name).u16(TYPE_A).u16(CLASS_IN).u32(120).u16(4).bytes(address)
                .toByteArray();
    }

    private static byte[] query(final String name) {
        return new WireBytes().header(0, 0, 1, 0, 0, 0)
                .name(name).u16(TYPE_A).u16(CLASS_IN).toByteArray();
    }

    /** Starts the host and lets probing finish unopposed. */
    private void claimTheName() {
        host.start();
        timer.advance(750);
    }

    // ---- probing (section 8.1) ----

    @Test
    public void itProbesThreeTimesAQuarterSecondApart() {
        host.start();

        timer.advance(0);
        Assert.assertEquals(1, link.multicasts.size());
        timer.advance(249);
        Assert.assertEquals(1, link.multicasts.size());
        timer.advance(1);
        Assert.assertEquals(2, link.multicasts.size());
        timer.advance(250);
        Assert.assertEquals(3, link.multicasts.size());
    }

    @Test
    public void aProbeAsksForAnyTypeAndProposesOurRecords() throws Exception {
        host.start();
        timer.advance(0);

        DnsMessage probe = lastMulticast();

        Assert.assertFalse("a query", probe.isResponse());
        Assert.assertEquals(1, probe.questions().size());
        DnsMessage.Question question = probe.questions().get(0);
        Assert.assertEquals("jdnss.local", WireNames.toText(question.name()));
        Assert.assertEquals(TYPE_ANY, question.type());
        Assert.assertEquals("QU, so a defender can answer at once", CLASS_IN | QU, question.qclass());
        // Section 8.2: the proposed records go in the authority section.
        Assert.assertEquals(1, probe.authorities().size());
        Assert.assertArrayEquals(OUR_ADDRESS.getAddress(), probe.authorities().get(0).rdata());
    }

    @Test
    public void theFirstProbeWaitsUpToAQuarterSecond() {
        // Section 8.1: so hosts powered on together don't probe in step.
        MdnsHost late = new MdnsHost("jdnss.local", List.of(OUR_ADDRESS), address -> true,
                link, timer, bound -> bound - 1, told::add);
        late.start();

        timer.advance(249);
        Assert.assertTrue(link.multicasts.isEmpty());
        timer.advance(1);
        Assert.assertEquals(1, link.multicasts.size());
    }

    @Test
    public void whileProbingTheNameIsntOursToAnswerFor() {
        host.start();
        timer.advance(0);

        receive(query("jdnss.local"));

        Assert.assertEquals("only the probe", 1, link.multicasts.size());
        Assert.assertTrue(link.unicasts.isEmpty());
        Assert.assertFalse(host.ownsName());
    }

    // ---- announcing (section 8.3) ----

    @Test
    public void unopposedItClaimsTheNameAndAnnouncesItTwiceOneSecondApart() throws Exception {
        claimTheName();

        Assert.assertTrue(host.ownsName());
        Assert.assertEquals("3 probes, 1 announcement", 4, link.multicasts.size());
        DnsMessage announcement = lastMulticast();
        Assert.assertTrue(announcement.isResponse());
        Assert.assertEquals(1, announcement.answers().size());
        Assert.assertEquals(CLASS_IN | CACHE_FLUSH, announcement.answers().get(0).rrclass());
        Assert.assertEquals(120, announcement.answers().get(0).ttl());

        timer.advance(1000);
        Assert.assertEquals(5, link.multicasts.size());
        Assert.assertTrue(lastMulticast().isResponse());

        // And then no more: section 8.3 forbids regular announcements.
        timer.advance(60_000);
        Assert.assertEquals(5, link.multicasts.size());
        Assert.assertEquals(List.of("jdnss.local is ours"), told);
    }

    @Test
    public void onceOwnedQueriesAreAnswered() {
        claimTheName();
        // Past both announcements, and a second more: section 6 allows a
        // record to be multicast only once a second.
        timer.advance(2_000);
        int before = link.multicasts.size();

        receive(query("jdnss.local"));

        Assert.assertEquals(before + 1, link.multicasts.size());
    }

    @Test
    public void onceOwnedAQuQueryIsAnsweredDirectly() {
        claimTheName();
        byte[] qu = new WireBytes().header(0, 0, 1, 0, 0, 0)
                .name("jdnss.local").u16(TYPE_A).u16(CLASS_IN | QU).toByteArray();

        receive(qu);

        Assert.assertEquals(1, link.unicasts.size());
    }

    @Test
    public void onceOwnedOtherNamesStillGetNothing() {
        claimTheName();
        int before = link.multicasts.size();

        receive(query("printer.local"));

        Assert.assertEquals(before, link.multicasts.size());
        Assert.assertTrue(link.unicasts.isEmpty());
    }

    @Test
    public void aNetworkFailureIsLoggedAndSurvived() {
        // The link may go down for a moment; the host carries on.
        link.broken = true;
        claimTheName();
        Assert.assertTrue(host.ownsName());

        receive(query("jdnss.local"));
        receive(new WireBytes().header(0, 0, 1, 0, 0, 0)
                .name("jdnss.local").u16(TYPE_A).u16(CLASS_IN | QU).toByteArray());

        Assert.assertTrue(link.multicasts.isEmpty());
        Assert.assertTrue(link.unicasts.isEmpty());
    }

    // ---- conflicts while probing (section 8.1) ----

    @Test
    public void ifSomeoneElseHasTheNameItTriesTheNextOne() throws Exception {
        host.start();
        timer.advance(0);

        receive(responseFor("jdnss.local", TYPE_A, new byte[] {10, 9, 9, 9}));
        timer.advance(0);

        Assert.assertEquals("jdnss-2.local", host.name());
        Assert.assertEquals("jdnss-2.local",
                WireNames.toText(lastMulticast().questions().get(0).name()));
        Assert.assertEquals("jdnss.local is in use: trying jdnss-2.local", told.get(0));

        timer.advance(750);
        Assert.assertTrue(host.ownsName());
        Assert.assertEquals("jdnss-2.local is ours", told.get(1));
    }

    @Test
    public void theNumberAtTheEndCountsUp() {
        host.start();
        for (int i = 0; i < 2; i++) {
            timer.advance(0);
            receive(responseFor(host.name(), TYPE_A, new byte[] {10, 9, 9, 9}));
        }

        Assert.assertEquals("jdnss-3.local", host.name());
    }

    @Test
    public void whileProbingARecordOfAnyTypeIsAConflict() {
        // Section 8.1: the probe asked for every type of record.
        host.start();
        timer.advance(0);

        receive(responseFor("jdnss.local", TYPE_TXT, new byte[] {3, 'a', 'b', 'c'}));

        Assert.assertEquals("jdnss-2.local", host.name());
    }

    @Test
    public void responsesBeforeTheFirstProbeAreIgnored() {
        // Section 8.1: they may be stale, answering someone's old probe.
        host.start();

        receive(responseFor("jdnss.local", TYPE_A, new byte[] {10, 9, 9, 9}));

        Assert.assertEquals("jdnss.local", host.name());
    }

    @Test
    public void recordsWithOurOwnDataAreNeverAConflict() {
        // Section 9: identical data may come from a proxy, or be our own
        // packet echoed back.
        host.start();
        timer.advance(0);

        receive(responseFor("jdnss.local", TYPE_A, OUR_ADDRESS.getAddress()));
        timer.advance(750);

        Assert.assertEquals("jdnss.local", host.name());
        Assert.assertTrue(host.ownsName());
    }

    @Test
    public void otherNamesAreNoConcernOfOurs() {
        host.start();
        timer.advance(0);

        receive(responseFor("printer.local", TYPE_A, new byte[] {10, 9, 9, 9}));

        Assert.assertEquals("jdnss.local", host.name());
    }

    @Test
    public void aConflictFromOffTheLinkIsIgnored() {
        // Otherwise anyone on the Internet could keep us from having a name.
        host.start();
        timer.advance(0);

        host.receive(new MdnsLink.Received(
                responseFor("jdnss.local", TYPE_A, new byte[] {10, 9, 9, 9}), FAR_AWAY));

        Assert.assertEquals("jdnss.local", host.name());
    }

    @Test
    public void malformedPacketsAreIgnored() {
        host.start();
        timer.advance(0);

        receive(new byte[] {1, 2, 3});

        Assert.assertEquals("jdnss.local", host.name());
    }

    @Test
    public void afterFifteenConflictsInTenSecondsItWaitsFiveSecondsBetweenTries() {
        // Section 8.1: so a bug, or an attacker, can't make us flood the link.
        host.start();
        for (int i = 0; i < 15; i++) {
            timer.advance(0);
            receive(responseFor(host.name(), TYPE_A, new byte[] {10, 9, 9, 9}));
        }
        int sent = link.multicasts.size();

        timer.advance(4_999);
        Assert.assertEquals(sent, link.multicasts.size());
        timer.advance(1);
        Assert.assertEquals(sent + 1, link.multicasts.size());
    }

    @Test
    public void conflictsOlderThanTenSecondsNoLongerCount() {
        host.start();
        for (int i = 0; i < 14; i++) {
            timer.advance(0);
            receive(responseFor(host.name(), TYPE_A, new byte[] {10, 9, 9, 9}));
        }
        timer.advance(10_000);
        // The fifteenth conflict, but the other fourteen have aged out.
        receive(responseFor(host.name(), TYPE_A, new byte[] {10, 9, 9, 9}));
        int sent = link.multicasts.size();

        timer.advance(0);

        Assert.assertEquals("no five-second wait", sent + 1, link.multicasts.size());
    }

    @Test
    public void aLostTiebreakCountsTowardTheLimitToo() {
        // Fourteen quick conflicts, then a lost tiebreak makes fifteen:
        // the wait is five seconds instead of one.
        host.start();
        for (int i = 0; i < 14; i++) {
            timer.advance(0);
            receive(responseFor(host.name(), TYPE_A, new byte[] {10, 9, 9, 9}));
        }
        timer.advance(0);
        receive(probeFor(host.name(), new byte[] {(byte) 192, (byte) 168, 1, 99}));
        int sent = link.multicasts.size();

        timer.advance(4_999);
        Assert.assertEquals(sent, link.multicasts.size());
        timer.advance(1);
        Assert.assertEquals(sent + 1, link.multicasts.size());
    }

    // ---- simultaneous probes (section 8.2) ----

    @Test
    public void againstALaterProposalItWaitsASecondAndProbesAgain() {
        host.start();
        timer.advance(0);

        receive(probeFor("jdnss.local", new byte[] {(byte) 192, (byte) 168, 1, 99}));
        timer.advance(999);
        Assert.assertEquals("no more probes for a second", 1, link.multicasts.size());

        timer.advance(1);
        Assert.assertEquals(2, link.multicasts.size());
        Assert.assertEquals("the same name: the winner may not be real", "jdnss.local",
                host.name());
    }

    @Test
    public void againstAnEarlierProposalItCarriesOn() {
        host.start();
        timer.advance(0);

        receive(probeFor("jdnss.local", new byte[] {(byte) 192, (byte) 168, 1, 10}));
        timer.advance(750);

        Assert.assertTrue(host.ownsName());
    }

    @Test
    public void ourOwnProbeEchoedBackIsIgnored() {
        host.start();
        timer.advance(0);

        receive(link.multicasts.get(0));
        timer.advance(750);

        Assert.assertTrue(host.ownsName());
    }

    @Test
    public void tiebreakingComparesBytesAsUnsigned() {
        // The example from section 8.2: 200 is later than 99, though as a
        // signed byte it would be -56.
        DnsMessage.WireRecord earlier = aRecord(169, 254, 99, 200);
        DnsMessage.WireRecord later = aRecord(169, 254, 200, 50);

        Assert.assertTrue(MdnsHost.compareForTiebreak(List.of(later), List.of(earlier)) > 0);
        Assert.assertTrue(MdnsHost.compareForTiebreak(List.of(earlier), List.of(later)) < 0);
    }

    @Test
    public void tiebreakingSortsAndThenComparesRecordByRecord() {
        // Section 8.2.1: sorted, the lists are compared pairwise; if one
        // runs out first, the other wins; identical lists don't conflict.
        DnsMessage.WireRecord a = aRecord(10, 0, 0, 1);
        DnsMessage.WireRecord b = aRecord(10, 0, 0, 2);

        Assert.assertEquals(0, MdnsHost.compareForTiebreak(List.of(a, b), List.of(b, a)));
        Assert.assertTrue(MdnsHost.compareForTiebreak(List.of(a, b), List.of(a)) > 0);
        Assert.assertTrue(MdnsHost.compareForTiebreak(List.of(a), List.of(a, b)) < 0);
    }

    @Test
    public void tiebreakingComparesClassThenTypeBeforeData() {
        DnsMessage.WireRecord address = aRecord(255, 255, 255, 255);
        DnsMessage.WireRecord text = new DnsMessage.WireRecord(
                WireBytes.name("x.local", true), TYPE_TXT, CLASS_IN, 120, new byte[] {0});
        DnsMessage.WireRecord otherClass = new DnsMessage.WireRecord(
                WireBytes.name("x.local", true), TYPE_A, 3, 120, new byte[] {0, 0, 0, 0});

        Assert.assertTrue("type 16 beats type 1",
                MdnsHost.compareForTiebreak(List.of(text), List.of(address)) > 0);
        Assert.assertTrue("class 3 beats class 1",
                MdnsHost.compareForTiebreak(List.of(otherClass), List.of(text)) > 0);
    }

    private static DnsMessage.WireRecord aRecord(final int... bytes) {
        byte[] rdata = new byte[bytes.length];
        for (int i = 0; i < bytes.length; i++) {
            rdata[i] = (byte) bytes[i];
        }
        return new DnsMessage.WireRecord(WireBytes.name("x.local", true), TYPE_A,
                CLASS_IN | CACHE_FLUSH, 120, rdata);
    }

    // ---- conflicts after claiming the name (section 9) ----

    @Test
    public void aConflictAfterClaimingTheNameMeansProbingAgain() {
        claimTheName();
        int before = link.multicasts.size();

        receive(responseFor("jdnss.local", TYPE_A, new byte[] {10, 9, 9, 9}));
        Assert.assertFalse("not ours until probing says so", host.ownsName());

        // Nobody defends the name, so it stays ours: three probes, then
        // announcements.  The first is held back, since the records were
        // multicast less than a second ago (section 6); the second goes.
        timer.advance(750);
        Assert.assertTrue(host.ownsName());
        Assert.assertEquals("jdnss.local", host.name());
        Assert.assertEquals(before + 3, link.multicasts.size());
        timer.advance(1_000);
        Assert.assertEquals(before + 4, link.multicasts.size());
    }

    @Test
    public void afterClaimingOnlyTheSameTypeConflicts() {
        // Section 9: same name, type and class, but different data.
        claimTheName();

        receive(responseFor("jdnss.local", TYPE_TXT, new byte[] {3, 'a', 'b', 'c'}));

        Assert.assertTrue(host.ownsName());
    }

    @Test
    public void ourOwnAnnouncementEchoedBackIsNoConflict() {
        claimTheName();

        receive(link.multicasts.get(link.multicasts.size() - 1));

        Assert.assertTrue(host.ownsName());
    }

    @Test
    public void announcementsFromAnEarlierClaimStopWhenProbingStartsAgain() throws Exception {
        claimTheName();
        receive(responseFor("jdnss.local", TYPE_A, new byte[] {10, 9, 9, 9}));
        // Just before the first claim's second announcement: re-probing.
        timer.advance(400);

        int probes = 0;
        int announcements = 0;
        for (byte[] sent : link.multicasts.subList(4, link.multicasts.size())) {
            if (parse(sent).isResponse()) {
                announcements++;
            } else {
                probes++;
            }
        }
        Assert.assertEquals(2, probes);
        Assert.assertEquals(0, announcements);
    }

    // ---- which packets reach the responder ----

    /** Claims the name, then waits until the rate limit allows answers again. */
    private void claimTheNameAndSettle() {
        claimTheName();
        timer.advance(2_000);
    }

    @Test
    public void aTypeOurNameDoesntHaveGetsAnNsecRecord() throws Exception {
        claimTheNameAndSettle();

        receive(new WireBytes().header(0, 0, 1, 0, 0, 0)
                .name("jdnss.local").u16(TYPE_TXT).u16(CLASS_IN).toByteArray());

        Assert.assertEquals(47, lastMulticast().answers().get(0).type());
    }

    @Test
    public void queriesWithAnUnknownOpcodeOrAnRcodeAreIgnored() {
        // Sections 18.3 and 18.11: these must be silently ignored.
        claimTheNameAndSettle();
        int before = link.multicasts.size();

        receive(new WireBytes().header(0, 5 << 11, 1, 0, 0, 0)
                .name("jdnss.local").u16(TYPE_A).u16(CLASS_IN).toByteArray());
        receive(new WireBytes().header(0, 1, 1, 0, 0, 0)
                .name("jdnss.local").u16(TYPE_A).u16(CLASS_IN).toByteArray());

        Assert.assertEquals(before, link.multicasts.size());
    }

    @Test
    public void aQueryFromOffTheLinkIsIgnored() {
        claimTheNameAndSettle();
        int before = link.multicasts.size();

        host.receive(new MdnsLink.Received(query("jdnss.local"), FAR_AWAY));

        Assert.assertEquals(before, link.multicasts.size());
    }

    @Test
    public void aPlainDnsClientIsAnsweredDirectlyAndAtOnce() throws Exception {
        // Section 6.7: dig asks from some port other than 5353.
        claimTheName();
        InetSocketAddress dig = new InetSocketAddress(NEIGHBOR.getAddress(), 40000);

        host.receive(new MdnsLink.Received(new WireBytes().header(0x1234, 0x0100, 1, 0, 0, 0)
                .name("jdnss.local").u16(TYPE_A).u16(CLASS_IN).toByteArray(), dig));

        Assert.assertEquals(List.of(dig), link.unicastsTo);
        Assert.assertEquals(0x1234, parse(link.unicasts.get(0)).id());
    }

    @Test
    public void aPlainDnsClientAskingForAnotherNameGetsNothing() {
        claimTheName();
        InetSocketAddress dig = new InetSocketAddress(NEIGHBOR.getAddress(), 40000);

        host.receive(new MdnsLink.Received(new WireBytes().header(0x1234, 0x0100, 1, 0, 0, 0)
                .name("printer.local").u16(TYPE_A).u16(CLASS_IN).toByteArray(), dig));

        Assert.assertTrue(link.unicasts.isEmpty());
    }

    @Test
    public void aResponseFromAnotherPortIsNeverAConflict() {
        // Section 6: a response must come from port 5353, or be ignored.
        claimTheName();

        host.receive(new MdnsLink.Received(
                responseFor("jdnss.local", TYPE_A, new byte[] {10, 9, 9, 9}),
                new InetSocketAddress(NEIGHBOR.getAddress(), 40000)));

        Assert.assertTrue(host.ownsName());
    }

    @Test
    public void lateKnownAnswersReachTheWaitingAnswer() {
        // Section 7.2: a query with TC set, then one with no questions and
        // the rest of the known answers, which include our A record.
        claimTheNameAndSettle();
        int before = link.multicasts.size();
        receive(new WireBytes().header(0, 0x0200, 1, 0, 0, 0)
                .name("jdnss.local").u16(TYPE_A).u16(CLASS_IN).toByteArray());

        receive(new WireBytes().header(0, 0, 0, 1, 0, 0)
                .name("jdnss.local").u16(TYPE_A).u16(CLASS_IN).u32(120).u16(4)
                .bytes(OUR_ADDRESS.getAddress()).toByteArray());
        timer.advance(1_000);

        Assert.assertEquals(before, link.multicasts.size());
    }

    @Test
    public void anotherHostSendingOurAnswerFirstSavesUsSendingIt() {
        // Section 7.4: e.g. a proxy answering for us.
        claimTheNameAndSettle();
        int before = link.multicasts.size();
        receive(new WireBytes().header(0, 0, 2, 0, 0, 0)
                .name("jdnss.local").u16(TYPE_A).u16(CLASS_IN)
                .name("printer.local").u16(TYPE_A).u16(CLASS_IN).toByteArray());

        receive(responseFor("jdnss.local", TYPE_A, OUR_ADDRESS.getAddress()));
        timer.advance(1_000);

        Assert.assertEquals(before, link.multicasts.size());
    }

    // ---- goodbyes (section 10.1) ----

    @Test
    public void stoppingSaysGoodbyeWithATtlOfZero() throws Exception {
        claimTheName();

        host.stop();

        DnsMessage goodbye = lastMulticast();
        Assert.assertTrue(goodbye.isResponse());
        Assert.assertEquals(0, goodbye.answers().get(0).ttl());
        Assert.assertArrayEquals(OUR_ADDRESS.getAddress(), goodbye.answers().get(0).rdata());
    }

    @Test
    public void afterStoppingItIsSilent() {
        claimTheName();
        host.stop();
        int sent = link.multicasts.size();

        receive(query("jdnss.local"));
        timer.advance(10_000);

        Assert.assertEquals(sent, link.multicasts.size());
    }

    @Test
    public void stoppingBeforeClaimingTheNameSendsNoGoodbye() {
        host.start();
        timer.advance(0);

        host.stop();
        timer.advance(10_000);

        Assert.assertEquals("just the first probe", 1, link.multicasts.size());
    }

    // ---- names ----

    @Test
    public void aNewNameChangesOnlyTheFirstLabel() {
        Assert.assertEquals("lab3-2.cs.local", MdnsHost.numberedName("lab3.cs.local", 2));
    }

    @Test
    public void aNewNameStaysWithinTheLabelLimit() {
        // RFC 1035: a label has at most 63 bytes.
        String renamed = MdnsHost.numberedName("a".repeat(63) + ".local", 12);

        Assert.assertEquals("a".repeat(60) + "-12.local", renamed);
    }

    @Test(expected = IllegalArgumentException.class)
    public void aHostNeedsAnAddress() {
        new MdnsHost("jdnss.local", List.of(), address -> true, link, timer, bound -> 0, told::add);
    }
}
