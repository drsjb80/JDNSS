package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.net.InetSocketAddress;
import java.util.List;

/**
 * When, how and whether answers are sent (RFC 6762 sections 5.4, 6, 6.3,
 * 6.4, 7.2 and 7.4), on a clock the test moves by hand.
 */
public class MdnsOutboxTest {
    private static final int TYPE_A = 1;
    private static final int TYPE_AAAA = 28;
    private static final int CLASS_IN = 1;
    private static final int CACHE_FLUSH = 0x8000;

    private static final InetSocketAddress ALICE =
            new InetSocketAddress(IpLiteral.parse("192.168.1.7"), MdnsResponder.MDNS_PORT);
    private static final InetSocketAddress BOB =
            new InetSocketAddress(IpLiteral.parse("192.168.1.8"), MdnsResponder.MDNS_PORT);

    private static final DnsMessage.WireRecord A_RECORD = record(TYPE_A, 120,
            new byte[] {(byte) 192, (byte) 168, 1, 50});
    private static final DnsMessage.WireRecord AAAA_RECORD = record(TYPE_AAAA, 120,
            IpLiteral.parse("fe80::50").getAddress());

    private final FakeMdnsTimer timer = new FakeMdnsTimer();
    private final FakeMdnsLink link = new FakeMdnsLink();
    // "Random" numbers are always 0, so delays are their shortest.
    private final MdnsOutbox outbox = new MdnsOutbox(link, timer, bound -> 0);

    private static DnsMessage.WireRecord record(final int type, final long ttl,
                                                final byte[] rdata) {
        return new DnsMessage.WireRecord(WireBytes.name("jdnss.local", true), type,
                CLASS_IN | CACHE_FLUSH, ttl, rdata);
    }

    private static MdnsResponder.Answer answer(final DnsMessage.WireRecord record,
                                               final MdnsResponder.Timing timing,
                                               final boolean unicast,
                                               final InetSocketAddress asker) {
        return new MdnsResponder.Answer(List.of(record), List.of(), timing, unicast, asker);
    }

    private static MdnsResponder.Answer now(final DnsMessage.WireRecord record) {
        return answer(record, MdnsResponder.Timing.NOW, false, ALICE);
    }

    private static DnsMessage parse(final byte[] message) throws Exception {
        return DnsMessage.parse(message);
    }

    // ---- delays (sections 6, 6.3 and 7.2) ----

    @Test
    public void aSingleQuestionsAnswerGoesAtOnce() throws Exception {
        outbox.send(now(A_RECORD));

        Assert.assertEquals(1, link.multicasts.size());
        DnsMessage sent = parse(link.multicasts.get(0));
        Assert.assertTrue(sent.isResponse());
        Assert.assertEquals(0, sent.id());
    }

    @Test
    public void severalQuestionsWaitTwentyToOneHundredTwentyMilliseconds() {
        outbox.send(answer(A_RECORD, MdnsResponder.Timing.SHORT_DELAY, false, ALICE));
        timer.advance(19);
        Assert.assertTrue(link.multicasts.isEmpty());
        timer.advance(1);
        Assert.assertEquals(1, link.multicasts.size());

        MdnsOutbox slowest = new MdnsOutbox(link, timer, bound -> bound - 1);
        slowest.send(answer(AAAA_RECORD, MdnsResponder.Timing.SHORT_DELAY, false, ALICE));
        timer.advance(119);
        Assert.assertEquals(1, link.multicasts.size());
        timer.advance(1);
        Assert.assertEquals(2, link.multicasts.size());
    }

    @Test
    public void moreKnownAnswersComingMeansWaitingFourToFiveHundredMilliseconds() {
        outbox.send(answer(A_RECORD, MdnsResponder.Timing.LONG_DELAY, false, ALICE));

        timer.advance(399);
        Assert.assertTrue(link.multicasts.isEmpty());
        timer.advance(1);
        Assert.assertEquals(1, link.multicasts.size());
    }

    // ---- grouping (section 6.4) ----

    @Test
    public void answersWaitingTogetherGoInOnePacket() throws Exception {
        outbox.send(answer(A_RECORD, MdnsResponder.Timing.SHORT_DELAY, false, ALICE));
        outbox.send(answer(AAAA_RECORD, MdnsResponder.Timing.SHORT_DELAY, false, BOB));

        timer.advance(1_000);

        Assert.assertEquals(1, link.multicasts.size());
        Assert.assertEquals(2, parse(link.multicasts.get(0)).answers().size());
    }

    @Test
    public void anAnswerThatCouldGoNowJoinsOneAlreadyWaiting() throws Exception {
        outbox.send(answer(A_RECORD, MdnsResponder.Timing.LONG_DELAY, false, ALICE));

        outbox.send(now(AAAA_RECORD));
        Assert.assertTrue("it waits for the other", link.multicasts.isEmpty());

        timer.advance(400);
        Assert.assertEquals(1, link.multicasts.size());
        Assert.assertEquals(2, parse(link.multicasts.get(0)).answers().size());
    }

    @Test
    public void aRecordIsntRepeatedInTheAdditionalSection() throws Exception {
        // B's answer is A's additional record, and the other way round.
        outbox.send(new MdnsResponder.Answer(List.of(A_RECORD), List.of(AAAA_RECORD),
                MdnsResponder.Timing.SHORT_DELAY, false, ALICE));
        outbox.send(new MdnsResponder.Answer(List.of(AAAA_RECORD), List.of(A_RECORD),
                MdnsResponder.Timing.SHORT_DELAY, false, BOB));

        timer.advance(1_000);

        DnsMessage sent = parse(link.multicasts.get(0));
        Assert.assertEquals(2, sent.answers().size());
        Assert.assertTrue(sent.additionals().isEmpty());
    }

    // ---- rate limits (section 6) ----

    @Test
    public void aRecordIsMulticastAtMostOnceASecond() {
        // Whoever asked again should have heard the first answer.
        outbox.send(now(A_RECORD));
        timer.advance(999);
        outbox.send(now(A_RECORD));
        Assert.assertEquals(1, link.multicasts.size());

        timer.advance(1);
        outbox.send(now(A_RECORD));
        Assert.assertEquals(2, link.multicasts.size());
    }

    @Test
    public void defendingOurNameMayRepeatARecordAfterAQuarterSecond() {
        // Section 6: the one exception, since a prober decides in 750 ms.
        outbox.send(now(A_RECORD));
        timer.advance(100);

        outbox.send(answer(A_RECORD, MdnsResponder.Timing.DEFEND, false, ALICE));
        timer.advance(149);
        Assert.assertEquals(1, link.multicasts.size());
        timer.advance(1);
        Assert.assertEquals(2, link.multicasts.size());
    }

    @Test
    public void announcementsAreRateLimitedButGoodbyesAreNot() {
        outbox.announce(List.of(A_RECORD));
        outbox.announce(List.of(A_RECORD));
        Assert.assertEquals(1, link.multicasts.size());

        // A goodbye is the last thing we send, so it can't wait.
        outbox.goodbye(List.of(A_RECORD));
        Assert.assertEquals(2, link.multicasts.size());
    }

    // ---- unicast or multicast (section 5.4) ----

    @Test
    public void aQuQuestionGetsAMulticastIfTheLinkHasntHeardTheRecordLately() {
        // Every other cache on the link needs refreshing too.
        outbox.send(answer(A_RECORD, MdnsResponder.Timing.NOW, true, ALICE));

        Assert.assertEquals(1, link.multicasts.size());
        Assert.assertTrue(link.unicasts.isEmpty());
    }

    @Test
    public void aQuQuestionIsAnsweredDirectlyIfTheLinkHeardTheRecordLately() {
        outbox.send(now(A_RECORD));

        timer.advance(29_999);
        outbox.send(answer(A_RECORD, MdnsResponder.Timing.NOW, true, BOB));
        Assert.assertEquals(List.of(BOB), link.unicastsTo);

        // A quarter of its 120-second TTL later, the link needs it again.
        timer.advance(1);
        outbox.send(answer(A_RECORD, MdnsResponder.Timing.NOW, true, BOB));
        Assert.assertEquals(2, link.multicasts.size());
    }

    @Test
    public void aDelayedUnicastAnswerWaitsToo() {
        outbox.send(now(A_RECORD));

        outbox.send(answer(A_RECORD, MdnsResponder.Timing.SHORT_DELAY, true, BOB));
        Assert.assertTrue(link.unicasts.isEmpty());
        timer.advance(20);
        Assert.assertEquals(1, link.unicasts.size());
    }

    @Test
    public void aProbesQuQuestionIsAlwaysAnsweredDirectly() {
        // Section 5.4: and multicast too, if the link hasn't heard it lately.
        outbox.send(answer(A_RECORD, MdnsResponder.Timing.DEFEND, true, ALICE));

        Assert.assertEquals(1, link.unicasts.size());
        Assert.assertEquals(1, link.multicasts.size());

        timer.advance(1_000);
        outbox.send(answer(A_RECORD, MdnsResponder.Timing.DEFEND, true, ALICE));
        Assert.assertEquals(2, link.unicasts.size());
        Assert.assertEquals("heard a second ago: unicast only", 1, link.multicasts.size());
    }

    // ---- known answers arriving later (section 7.2) ----

    /** Alice asked with TC set, so her answer waits for her other known answers. */
    private void aliceAsksWithMoreToCome() {
        outbox.send(answer(A_RECORD, MdnsResponder.Timing.LONG_DELAY, false, ALICE));
    }

    @Test
    public void aLateKnownAnswerTakesARecordOutOfTheWaitingAnswer() {
        aliceAsksWithMoreToCome();

        outbox.knownAnswers(ALICE, List.of(A_RECORD), false);
        timer.advance(1_000);

        Assert.assertTrue(link.multicasts.isEmpty());
    }

    @Test
    public void butNotIfSomeoneElseAskedForItToo() {
        aliceAsksWithMoreToCome();
        outbox.send(answer(A_RECORD, MdnsResponder.Timing.SHORT_DELAY, false, BOB));

        outbox.knownAnswers(ALICE, List.of(A_RECORD), false);
        timer.advance(1_000);

        Assert.assertEquals(1, link.multicasts.size());
    }

    @Test
    public void andNotIfItIsNearlyExpired() {
        aliceAsksWithMoreToCome();

        outbox.knownAnswers(ALICE, List.of(record(TYPE_A, 59, A_RECORD.rdata())), false);
        timer.advance(1_000);

        Assert.assertEquals(1, link.multicasts.size());
    }

    @Test
    public void stillMoreKnownAnswersComingMeansWaitingLonger() {
        aliceAsksWithMoreToCome();
        timer.advance(300);

        outbox.knownAnswers(ALICE, List.of(), true);
        timer.advance(399);
        Assert.assertTrue(link.multicasts.isEmpty());
        timer.advance(1);
        Assert.assertEquals(1, link.multicasts.size());
    }

    // ---- another host answering first (section 7.4) ----

    @Test
    public void anAnswerAnotherHostJustSentIsntSentAgain() {
        outbox.send(answer(A_RECORD, MdnsResponder.Timing.SHORT_DELAY, false, ALICE));

        outbox.sawResponse(List.of(A_RECORD));
        timer.advance(1_000);

        Assert.assertTrue(link.multicasts.isEmpty());
    }

    @Test
    public void butOnlyIfItsTtlWasAtLeastOurs() {
        outbox.send(answer(A_RECORD, MdnsResponder.Timing.SHORT_DELAY, false, ALICE));

        outbox.sawResponse(List.of(record(TYPE_A, 60, A_RECORD.rdata()), AAAA_RECORD));
        timer.advance(1_000);

        Assert.assertEquals(1, link.multicasts.size());
    }

    // ---- starting over ----

    @Test
    public void clearingDropsEverythingWaiting() {
        outbox.send(now(A_RECORD));
        outbox.send(answer(AAAA_RECORD, MdnsResponder.Timing.SHORT_DELAY, false, ALICE));
        outbox.send(answer(A_RECORD, MdnsResponder.Timing.SHORT_DELAY, true, BOB));

        outbox.clear();
        timer.advance(1_000);

        Assert.assertEquals("only the first, sent before clearing", 1, link.multicasts.size());
        Assert.assertTrue(link.unicasts.isEmpty());
    }

    @Test
    public void aDefenseWaitingForItsQuarterSecondIsDroppedByClearing() {
        outbox.send(now(A_RECORD));
        outbox.send(answer(A_RECORD, MdnsResponder.Timing.DEFEND, false, ALICE));

        outbox.clear();
        timer.advance(1_000);

        Assert.assertEquals(1, link.multicasts.size());
    }

    @Test
    public void aBrokenLinkIsLoggedAndSurvived() {
        link.broken = true;

        outbox.send(now(A_RECORD));
        outbox.send(answer(AAAA_RECORD, MdnsResponder.Timing.DEFEND, true, ALICE));

        Assert.assertTrue(link.multicasts.isEmpty());
    }
}
