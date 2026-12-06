package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.IntUnaryOperator;

/**
 * When, how, and whether to send our answers: the timing rules of
 * RFC 6762.  MdnsResponder decides what the answer is; this decides the
 * rest.
 * <ul>
 * <li>Delays (sections 6, 6.3 and 7.2): at once for a single question or a
 *     probe, 20-120 ms for several questions, 400-500 ms while more
 *     known answers are on their way.</li>
 * <li>Grouping (section 6.4): answers waiting to go out are sent together,
 *     in one packet.</li>
 * <li>Rate limits (section 6): a record is multicast at most once a second
 *     (every 250 ms when defending our name), so a bug or an attacker
 *     can't make us flood the link.</li>
 * <li>Unicast or multicast (section 5.4): a QU question is answered
 *     directly only if every cache on the link heard the records recently;
 *     otherwise everyone gets them.</li>
 * <li>Known answers that arrive late (section 7.2), and the same answer
 *     sent by another host first (section 7.4), take records out of an
 *     answer that is still waiting.</li>
 * </ul>
 *
 * Not thread safe, on purpose: like MdnsHost, it runs on the event thread only.
 */
final class MdnsOutbox {
    private static final Logger logger = JDNSS.logger;

    private static final long MILLIS_PER_SECOND = 1_000;
    // Section 6: the shortest gap between multicasts of the same record.
    private static final long MIN_MULTICAST_GAP_MILLIS = 1_000;
    private static final long MIN_DEFENSE_GAP_MILLIS = 250;
    // Sections 6.3 and 7.2: random delays, as [shortest, longest].
    private static final int SHORT_DELAY_MILLIS = 20;
    private static final int SHORT_DELAY_SPREAD = 100;
    private static final int LONG_DELAY_MILLIS = 400;
    private static final int LONG_DELAY_SPREAD = 100;

    /**
     * A record, as far as "is this the same record?" goes: its name
     * (lowercased), type and data.  WireRecord's own equals compares
     * arrays by identity, so it can't be a map key.
     */
    private record Key(String name, int type, String rdata) {
        static Key of(final DnsMessage.WireRecord record) {
            return new Key(WireNames.toText(record.name()).toLowerCase(Locale.ROOT),
                    record.type(), HexFormat.of().formatHex(record.rdata()));
        }
    }

    /** A record waiting to be multicast, and the hosts that asked for it. */
    private static final class Waiting {
        private final DnsMessage.WireRecord record;
        private final Set<InetSocketAddress> askers = new HashSet<>();

        private Waiting(final DnsMessage.WireRecord record) {
            this.record = record;
        }
    }

    private final MdnsSender link;
    private final MdnsTimer timer;
    private final IntUnaryOperator randomBelow;

    /** When each of our records was last multicast. */
    private final Map<Key, Long> lastMulticast = new HashMap<>();
    /** The next multicast answer, being gathered (section 6.4). */
    private final Map<Key, Waiting> waitingAnswers = new LinkedHashMap<>();
    private final Map<Key, DnsMessage.WireRecord> waitingAdditionals = new LinkedHashMap<>();
    private boolean flushScheduled;
    private long flushAtMillis;
    /** Counts reschedules of the flush, so a flush that was moved does nothing. */
    private int flushNumber;
    /** Counts clear()s, so a delayed send from before one does nothing. */
    private int epoch;

    /**
     * @param link        where packets are sent
     * @param timer       the clock, and where delayed jobs run
     * @param randomBelow a random number from 0 up to, but not including, its argument
     */
    MdnsOutbox(final MdnsSender link, final MdnsTimer timer, final IntUnaryOperator randomBelow) {
        this.link = link;
        this.timer = timer;
        this.randomBelow = randomBelow;
    }

    /** Sends answer when, where and as the rules say. */
    void send(final MdnsResponder.Answer answer) {
        boolean defending = MdnsResponder.Timing.DEFEND == answer.timing();

        if (answer.unicastRequested()) {
            if (defending) {
                // Section 5.4: always answer a probe's QU question directly,
                // since the prober has only 750 ms to hear us; multicast too
                // if the link hasn't heard these records lately.
                unicast(answer);
                if (!allMulticastWithin(answer.answers(), quarterTtlMillis(answer))) {
                    multicastDefense(answer);
                }
                return;
            }
            if (allMulticastWithin(answer.answers(), quarterTtlMillis(answer))) {
                long delay = delayFor(answer.timing());
                if (0 == delay) {
                    unicast(answer);
                } else {
                    laterInThisEpoch(delay, () -> unicast(answer));
                }
                return;
            }
            // Section 5.4: not multicast in the last quarter of their TTL, so
            // the other caches on the link need them too: multicast instead.
        }

        if (defending) {
            multicastDefense(answer);
        } else {
            addToNextMulticast(answer, delayFor(answer.timing()));
        }
    }

    /** Section 8.3: our records, to everyone, within the usual rate limit. */
    void announce(final List<DnsMessage.WireRecord> records) {
        List<DnsMessage.WireRecord> allowed = notMulticastWithin(records, MIN_MULTICAST_GAP_MILLIS);
        if (!allowed.isEmpty()) {
            multicast(allowed, List.of());
        }
    }

    /**
     * Section 10.1: our records with a TTL of zero.  Not rate limited:
     * it is the last thing we ever send, so it can't be sent later.
     */
    void goodbye(final List<DnsMessage.WireRecord> records) {
        sendMulticast(MdnsMessages.goodbye(records));
    }

    /**
     * Section 7.2: a query with no questions carries more known answers
     * for an earlier query that had TC set.  A waiting record that only
     * this host asked for, and that it turns out to have, needn't be sent.
     * If TC is set again, still more are coming, so we wait longer.
     */
    void knownAnswers(final InetSocketAddress asker, final List<DnsMessage.WireRecord> known,
                      final boolean moreComing) {
        Iterator<Waiting> waiting = waitingAnswers.values().iterator();
        while (waiting.hasNext()) {
            Waiting candidate = waiting.next();
            if (Set.of(asker).equals(candidate.askers) && isKnown(candidate.record, known)) {
                waiting.remove();
            }
        }
        if (moreComing && flushScheduled) {
            flushAt(Math.max(flushAtMillis, timer.nowMillis() + delayFor(
                    MdnsResponder.Timing.LONG_DELAY)));
        }
    }

    /**
     * Section 7.4: another host has just sent records we were about to
     * send.  Any it sent with at least our TTL count as sent by us.
     */
    void sawResponse(final List<DnsMessage.WireRecord> theirs) {
        Iterator<Map.Entry<Key, Waiting>> waiting = waitingAnswers.entrySet().iterator();
        while (waiting.hasNext()) {
            Map.Entry<Key, Waiting> candidate = waiting.next();
            DnsMessage.WireRecord ours = candidate.getValue().record;
            for (DnsMessage.WireRecord record : theirs) {
                if (MdnsResponder.isSameRecord(record, ours) && record.ttl() >= ours.ttl()) {
                    waiting.remove();
                    lastMulticast.put(candidate.getKey(), timer.nowMillis());
                    break;
                }
            }
        }
    }

    /**
     * Drops everything waiting to be sent, as when a conflict means our
     * records may not be ours any more.
     */
    void clear() {
        waitingAnswers.clear();
        waitingAdditionals.clear();
        flushScheduled = false;
        flushNumber++;
        epoch++;
    }

    // ---- multicast answers, gathered and rate limited ----

    /**
     * Section 6.4: answers waiting to go out are gathered into one packet.
     * One that could go sooner may wait for a later one to join it.
     */
    private void addToNextMulticast(final MdnsResponder.Answer answer, final long delayMillis) {
        // Nothing waiting and no reason to wait: send it now (section 6
        // asks for 10 ms at most).
        if (0 == delayMillis && !flushScheduled) {
            List<DnsMessage.WireRecord> allowed =
                    notMulticastWithin(answer.answers(), MIN_MULTICAST_GAP_MILLIS);
            if (!allowed.isEmpty()) {
                multicast(allowed, additionalsNotIn(answer.additionals(), allowed));
            }
            return;
        }

        for (DnsMessage.WireRecord record : answer.answers()) {
            waitingAnswers.computeIfAbsent(Key.of(record), key -> new Waiting(record))
                    .askers.add(answer.asker());
        }
        for (DnsMessage.WireRecord record : answer.additionals()) {
            waitingAdditionals.putIfAbsent(Key.of(record), record);
        }
        long sendAt = timer.nowMillis() + delayMillis;
        flushAt(flushScheduled ? Math.max(flushAtMillis, sendAt) : sendAt);
    }

    private void flushAt(final long atMillis) {
        flushScheduled = true;
        flushAtMillis = atMillis;
        flushNumber++;
        int thisFlush = flushNumber;
        timer.after(atMillis - timer.nowMillis(), () -> {
            if (thisFlush == flushNumber) {
                flush();
            }
        });
    }

    /** Sends whatever is waiting, less anything multicast in the last second. */
    private void flush() {
        List<DnsMessage.WireRecord> answers = new ArrayList<>();
        for (Waiting waiting : waitingAnswers.values()) {
            answers.add(waiting.record);
        }
        List<DnsMessage.WireRecord> allowed = notMulticastWithin(answers, MIN_MULTICAST_GAP_MILLIS);
        List<DnsMessage.WireRecord> additionals =
                additionalsNotIn(new ArrayList<>(waitingAdditionals.values()), allowed);

        waitingAnswers.clear();
        waitingAdditionals.clear();
        flushScheduled = false;
        if (!allowed.isEmpty()) {
            multicast(allowed, additionals);
        }
    }

    /**
     * Section 6: answering a probe is the one time a record may be
     * multicast again within a second, but still not within 250 ms.
     */
    private void multicastDefense(final MdnsResponder.Answer answer) {
        long now = timer.nowMillis();
        long wait = 0;
        for (DnsMessage.WireRecord record : answer.answers()) {
            Long last = lastMulticast.get(Key.of(record));
            if (last != null) {
                wait = Math.max(wait, last + MIN_DEFENSE_GAP_MILLIS - now);
            }
        }
        if (0 == wait) {
            multicast(answer.answers(), answer.additionals());
        } else {
            laterInThisEpoch(wait, () -> multicast(answer.answers(), answer.additionals()));
        }
    }

    // ---- helpers ----

    private long delayFor(final MdnsResponder.Timing timing) {
        switch (timing) {
            case SHORT_DELAY:
                return SHORT_DELAY_MILLIS + randomBelow.applyAsInt(SHORT_DELAY_SPREAD + 1);
            case LONG_DELAY:
                return LONG_DELAY_MILLIS + randomBelow.applyAsInt(LONG_DELAY_SPREAD + 1);
            default:
                return 0;
        }
    }

    /** A quarter of the shortest TTL among the answers (section 5.4). */
    private static long quarterTtlMillis(final MdnsResponder.Answer answer) {
        long shortest = Long.MAX_VALUE;
        for (DnsMessage.WireRecord record : answer.answers()) {
            shortest = Math.min(shortest, record.ttl());
        }
        return shortest * MILLIS_PER_SECOND / 4;
    }

    private boolean allMulticastWithin(final List<DnsMessage.WireRecord> records,
                                       final long millis) {
        return notMulticastWithin(records, millis).isEmpty();
    }

    /** The records that haven't been multicast in the last millis milliseconds. */
    private List<DnsMessage.WireRecord> notMulticastWithin(
            final List<DnsMessage.WireRecord> records, final long millis) {
        long now = timer.nowMillis();
        List<DnsMessage.WireRecord> stale = new ArrayList<>();
        for (DnsMessage.WireRecord record : records) {
            Long last = lastMulticast.get(Key.of(record));
            if (last == null || now - last >= millis) {
                stale.add(record);
            }
        }
        return stale;
    }

    private static List<DnsMessage.WireRecord> additionalsNotIn(
            final List<DnsMessage.WireRecord> additionals,
            final List<DnsMessage.WireRecord> answers) {
        List<DnsMessage.WireRecord> extra = new ArrayList<>();
        for (DnsMessage.WireRecord additional : additionals) {
            boolean alreadyAnAnswer = false;
            for (DnsMessage.WireRecord answer : answers) {
                if (MdnsResponder.isSameRecord(additional, answer)) {
                    alreadyAnAnswer = true;
                }
            }
            if (!alreadyAnAnswer) {
                extra.add(additional);
            }
        }
        return extra;
    }

    private static boolean isKnown(final DnsMessage.WireRecord ours,
                                   final List<DnsMessage.WireRecord> known) {
        for (DnsMessage.WireRecord record : known) {
            // Section 7.1's rule: known with at least half its TTL left.
            if (MdnsResponder.isSameRecord(record, ours) && record.ttl() >= ours.ttl() / 2) {
                return true;
            }
        }
        return false;
    }

    /** Runs job after delayMillis, unless clear() has been called by then. */
    private void laterInThisEpoch(final long delayMillis, final Runnable job) {
        int scheduledIn = epoch;
        timer.after(delayMillis, () -> {
            if (scheduledIn == epoch) {
                job.run();
            }
        });
    }

    private void multicast(final List<DnsMessage.WireRecord> answers,
                           final List<DnsMessage.WireRecord> additionals) {
        long now = timer.nowMillis();
        for (DnsMessage.WireRecord record : answers) {
            lastMulticast.put(Key.of(record), now);
        }
        for (DnsMessage.WireRecord record : additionals) {
            lastMulticast.put(Key.of(record), now);
        }
        sendMulticast(MdnsMessages.response(0, List.of(), answers, additionals));
    }

    private void unicast(final MdnsResponder.Answer answer) {
        byte[] message = MdnsMessages.response(0, List.of(), answer.answers(),
                answer.additionals());
        try {
            link.sendUnicast(message, answer.asker());
        } catch (IOException e) {
            logger.warn("Couldn't send a reply: {}", e.getMessage());
        }
    }

    private void sendMulticast(final byte[] message) {
        try {
            link.sendMulticast(message);
        } catch (IOException e) {
            logger.warn("Couldn't send to the link: {}", e.getMessage());
        }
    }
}
