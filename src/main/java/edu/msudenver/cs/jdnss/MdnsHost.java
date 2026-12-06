package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntUnaryOperator;
import java.util.function.Predicate;

/**
 * A host's life on the link, from RFC 6762 sections 8, 9 and 10.1:
 * <ol>
 * <li>Probe: ask three times, a quarter second apart, whether anyone is
 *     already using our names (section 8.1).  If someone is, try the next
 *     name: jdnss-2.local, jdnss-3.local and so on for the host, and
 *     "Lab Web (2)", "Lab Web (3)" for a service (section 9).</li>
 * <li>Claim the names and announce them twice, a second apart, so every
 *     cache on the link learns them (section 8.3).</li>
 * <li>Answer queries (MdnsResponder decides the answer, MdnsOutbox when
 *     and how to send it), and watch for anyone else answering for our
 *     names with different data.  If they do, go back to probing to
 *     settle who keeps them (section 9).</li>
 * <li>On shutdown, say goodbye: our records with a TTL of zero, so caches
 *     forget them at once instead of in two minutes (section 10.1).</li>
 * </ol>
 * A host has one name of its own, such as "jdnss.local", and may
 * advertise a service, whose instance name, such as
 * "Lab Web._http._tcp.local", is also ours alone.  The two are probed for
 * together and renamed separately: a clash over one leaves the other be.
 *
 * Not thread safe, on purpose: every method, and every job given to the
 * MdnsTimer, must run on one thread (EventLoop's).  The state is then only
 * ever touched by that thread, so it needs no locks.
 */
final class MdnsHost {
    private static final Logger logger = JDNSS.logger;

    // Section 8.1: three probes, 250 ms apart, the first after 0-250 ms.
    private static final int PROBES = 3;
    private static final long PROBE_INTERVAL_MILLIS = 250;
    private static final int MAX_FIRST_PROBE_DELAY_MILLIS = 250;
    // Section 8.1: after fifteen conflicts in ten seconds, wait five
    // seconds before each probe, so a bug or an attacker can't make us
    // flood the link.
    private static final int CONFLICT_LIMIT = 15;
    private static final long CONFLICT_WINDOW_MILLIS = 10_000;
    private static final long SLOW_PROBE_DELAY_MILLIS = 5_000;
    // Section 8.2: losing a tiebreak means waiting a second, then probing again.
    private static final long TIEBREAK_LOSER_DELAY_MILLIS = 1_000;
    // Section 8.3: at least two announcements, one second apart.
    private static final int ANNOUNCEMENTS = 2;
    private static final long ANNOUNCEMENT_INTERVAL_MILLIS = 1_000;

    private static final int CLASS_MASK = 0x7fff; // the class without the cache-flush bit
    private static final int MAX_LABEL_LENGTH = 63;

    /** The order section 8.2 compares records in: class, then type, then data as unsigned bytes. */
    private static final Comparator<DnsMessage.WireRecord> TIEBREAK_ORDER =
            Comparator.comparingInt((DnsMessage.WireRecord record) -> record.rrclass() & CLASS_MASK)
                    .thenComparingInt(DnsMessage.WireRecord::type)
                    .thenComparing(DnsMessage.WireRecord::rdata, Arrays::compareUnsigned);

    private enum State { PROBING, OWNED, STOPPED }

    private final String firstName;
    /** The service as asked for, or null for none. */
    private final DnssdService firstService;
    private final List<InetAddress> addresses;
    private final Predicate<InetAddress> onLink;
    private final MdnsSender link;
    private final MdnsTimer timer;
    private final IntUnaryOperator randomBelow;
    private final Consumer<String> tell;
    /** When recent conflicts happened, oldest first. */
    private final Deque<Long> recentConflicts = new ArrayDeque<>();
    private final MdnsOutbox outbox;

    private State state = State.PROBING;
    private int nameNumber = 1;
    private int serviceNumber = 1;
    private String name;
    private DnssdService service;
    private MdnsRecords records;
    private MdnsResponder responder;
    private int probesSent;
    /**
     * Counts each fresh start of probing.  A timer job remembers the
     * generation it was scheduled in and does nothing if probing has
     * started over since: no need to find and cancel old jobs.
     */
    private int generation;

    /**
     * @param hostName    the name we would like, such as "jdnss.local"
     * @param addresses   our addresses on the link; at least one
     * @param onLink      true for an address on our link; nothing else is listened to
     * @param link        where packets are sent
     * @param timer       the clock, and where delayed jobs run
     * @param randomBelow a random number from 0 up to, but not including, its argument
     * @param tell        shows a message to the person running us (section 9 asks for this)
     */
    MdnsHost(final String hostName, final List<InetAddress> addresses,
             final Predicate<InetAddress> onLink, final MdnsSender link, final MdnsTimer timer,
             final IntUnaryOperator randomBelow, final Consumer<String> tell) {
        this(hostName, null, addresses, onLink, link, timer, randomBelow, tell);
    }

    /**
     * A host that also advertises a service.
     *
     * @param service the service, or null for none
     * @see #MdnsHost(String, List, Predicate, MdnsLink, MdnsTimer, IntUnaryOperator, Consumer)
     */
    MdnsHost(final String hostName, final DnssdService service,
             final List<InetAddress> addresses, final Predicate<InetAddress> onLink,
             final MdnsSender link, final MdnsTimer timer, final IntUnaryOperator randomBelow,
             final Consumer<String> tell) {
        if (addresses.isEmpty()) {
            throw new IllegalArgumentException("a host needs at least one address");
        }
        this.firstName = hostName;
        this.firstService = service;
        this.addresses = List.copyOf(addresses);
        this.onLink = onLink;
        this.link = link;
        this.timer = timer;
        this.randomBelow = randomBelow;
        this.tell = tell;
        this.outbox = new MdnsOutbox(link, timer, randomBelow);
        this.name = hostName;
        this.service = service;
        useNames();
    }

    /** The host name we have, or are probing for. */
    String name() {
        return name;
    }

    /** The service under the name we have or are probing for, or null for none. */
    DnssdService service() {
        return service;
    }

    /** True once probing has succeeded, until a conflict or stop(). */
    boolean ownsName() {
        return State.OWNED == state;
    }

    /** Begins probing for the name. */
    void start() {
        startProbing(randomBelow.applyAsInt(MAX_FIRST_PROBE_DELAY_MILLIS + 1));
    }

    /** Sends goodbyes if the name is ours, then goes silent for good. */
    void stop() {
        if (State.OWNED == state) {
            outbox.goodbye(records.all());
        }
        state = State.STOPPED;
    }

    /** Handles one packet from the link. */
    void receive(final MdnsLink.Received received) {
        // Section 11: nothing from off the link counts, or anyone on the
        // Internet could keep us from ever having a name.
        if (State.STOPPED == state || !onLink.test(received.sender().getAddress())) {
            return;
        }
        DnsMessage message;
        try {
            message = DnsMessage.parse(received.packet());
        } catch (MalformedMessageException e) {
            return;
        }
        // Section 18.3 and 18.11: an opcode or rcode other than zero means
        // the message must be ignored.  Section 6: so must a response from
        // any port but 5353, since it can't be from an mDNS responder.
        boolean fromMdnsPort = MdnsResponder.MDNS_PORT == received.sender().getPort();
        if (0 != message.opcode() || 0 != message.rcode()
                || (message.isResponse() && !fromMdnsPort)) {
            return;
        }

        if (State.PROBING == state) {
            whileProbing(message);
        } else {
            whileOwned(message, received);
        }
    }

    // ---- probing (section 8.1) ----

    private void startProbing(final long delayMillis) {
        // Answers still waiting to go out may be for records that aren't
        // ours any more.
        outbox.clear();
        state = State.PROBING;
        probesSent = 0;
        generation++;
        later(delayMillis, this::sendProbe);
    }

    private void sendProbe() {
        // Shared records, such as browse pointers, aren't probed for:
        // others may have them too (section 8.1).
        multicast(MdnsMessages.probe(records.uniqueNames(), records.unique()));
        probesSent++;
        if (probesSent < PROBES) {
            later(PROBE_INTERVAL_MILLIS, this::sendProbe);
        } else {
            later(PROBE_INTERVAL_MILLIS, this::claimName);
        }
    }

    private void whileProbing(final DnsMessage message) {
        if (message.isResponse()) {
            // Section 8.1: responses that arrive before our first probe
            // can't be answering it; they may be stale, so they don't count.
            // Once we have asked for "ANY", a record of any type is a conflict.
            if (probesSent > 0) {
                List<byte[]> taken = conflictingNames(message, true);
                if (!taken.isEmpty()) {
                    tryNextNames(taken);
                }
            }
            return;
        }
        // A query that proposes records for one of our names is another
        // host probing for it at the same moment (section 8.2).  Each name
        // is a separate contest, decided by that name's records alone.
        for (byte[] ourName : records.uniqueNames()) {
            List<DnsMessage.WireRecord> theirs = recordsNamed(ourName, message.authorities());
            if (!theirs.isEmpty() && compareForTiebreak(records.named(ourName), theirs) < 0) {
                loseTiebreak();
                return;
            }
        }
    }

    /**
     * Section 9: give up each name that is taken and try the next one.
     * The person running us is told, since the name they asked for isn't
     * the one they'll get.
     */
    private void tryNextNames(final List<byte[]> taken) {
        noteConflict();
        for (byte[] takenName : taken) {
            if (records.isInstanceName(takenName)) {
                String oldName = service.fullName();
                serviceNumber++;
                service = firstService.numbered(serviceNumber);
                tell.accept(oldName + " is in use: trying " + service.fullName());
            } else {
                String oldName = name;
                nameNumber++;
                name = numberedName(firstName, nameNumber);
                tell.accept(oldName + " is in use: trying " + name);
            }
        }
        useNames();
        startProbing(nextProbeDelay());
    }

    /**
     * Section 8.2: the other host's proposal won.  If that host is real,
     * it will own the name in a second and defend it against our next
     * probe.  If it was only a stale packet, perhaps our own echoed back,
     * nobody will answer and the name is ours after all.
     */
    private void loseTiebreak() {
        noteConflict();
        logger.info("Another host is probing for {}: trying again in a second", name);
        startProbing(tooManyConflicts() ? SLOW_PROBE_DELAY_MILLIS : TIEBREAK_LOSER_DELAY_MILLIS);
    }

    private long nextProbeDelay() {
        if (tooManyConflicts()) {
            return SLOW_PROBE_DELAY_MILLIS;
        }
        return randomBelow.applyAsInt(MAX_FIRST_PROBE_DELAY_MILLIS + 1);
    }

    private void noteConflict() {
        long now = timer.nowMillis();
        recentConflicts.addLast(now);
        while (recentConflicts.peekFirst() <= now - CONFLICT_WINDOW_MILLIS) {
            recentConflicts.removeFirst();
        }
    }

    private boolean tooManyConflicts() {
        return recentConflicts.size() >= CONFLICT_LIMIT;
    }

    // ---- announcing (section 8.3) ----

    private void claimName() {
        state = State.OWNED;
        tell.accept(name + " is ours");
        if (service != null) {
            tell.accept(service.fullName() + " is ours");
        }
        announce(1);
    }

    private void announce(final int number) {
        outbox.announce(records.all());
        if (number < ANNOUNCEMENTS) {
            later(ANNOUNCEMENT_INTERVAL_MILLIS, () -> announce(number + 1));
        }
    }

    // ---- once the name is ours (section 9) ----

    private void whileOwned(final DnsMessage message, final MdnsLink.Received received) {
        if (message.isResponse()) {
            // Someone else answered for one of our names, with different
            // data.  Probing again decides which of us keeps it.
            if (!conflictingNames(message, false).isEmpty()) {
                noteConflict();
                logger.info("Another host answered for {}: probing again", name);
                startProbing(nextProbeDelay());
            } else {
                outbox.sawResponse(message.answers());
            }
            return;
        }

        InetSocketAddress asker = received.sender();
        if (MdnsResponder.MDNS_PORT != asker.getPort()) {
            // Section 6.7: a plain DNS client, answered at once and directly.
            byte[] reply = responder.legacyReply(message);
            if (reply != null) {
                unicast(reply, asker);
            }
        } else if (message.questions().isEmpty()) {
            // Section 7.2: more known answers for a query that had TC set.
            outbox.knownAnswers(asker, message.answers(), message.isTruncated());
        } else {
            MdnsResponder.Answer answer = responder.answer(message, asker);
            if (answer != null) {
                outbox.send(answer);
            }
        }
    }

    // ---- what counts as a conflict ----

    /**
     * Those of our unique names for which message has a record that isn't
     * one of ours.  Records identical to one of ours never conflict
     * (section 9): they may come from a proxy, or be our own packet echoed
     * back.  Shared names, such as "_http._tcp.local", can't conflict:
     * every host may have records there.
     *
     * @param anyType while probing for "ANY", a record of any type
     *                conflicts (section 8.1); after that, only one with the
     *                same type and class as one of ours (section 9)
     */
    private List<byte[]> conflictingNames(final DnsMessage message, final boolean anyType) {
        List<DnsMessage.WireRecord> all = new ArrayList<>(message.answers());
        all.addAll(message.authorities());
        all.addAll(message.additionals());

        List<byte[]> conflicting = new ArrayList<>();
        for (byte[] ourName : records.uniqueNames()) {
            List<DnsMessage.WireRecord> ours = records.named(ourName);
            for (DnsMessage.WireRecord theirs : recordsNamed(ourName, all)) {
                if (!isAmong(theirs, ours) && (anyType || hasTypeAndClassOfOne(theirs, ours))) {
                    conflicting.add(ourName);
                    break;
                }
            }
        }
        return conflicting;
    }

    private static List<DnsMessage.WireRecord> recordsNamed(
            final byte[] name, final List<DnsMessage.WireRecord> candidates) {
        List<DnsMessage.WireRecord> named = new ArrayList<>();
        for (DnsMessage.WireRecord record : candidates) {
            if (WireNames.equalsIgnoreCase(record.name(), name)) {
                named.add(record);
            }
        }
        return named;
    }

    private static boolean isAmong(final DnsMessage.WireRecord theirs,
                                   final List<DnsMessage.WireRecord> ours) {
        for (DnsMessage.WireRecord mine : ours) {
            if (hasSameTypeAndClass(mine, theirs) && Arrays.equals(mine.rdata(), theirs.rdata())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasTypeAndClassOfOne(final DnsMessage.WireRecord theirs,
                                                final List<DnsMessage.WireRecord> ours) {
        for (DnsMessage.WireRecord mine : ours) {
            if (hasSameTypeAndClass(mine, theirs)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasSameTypeAndClass(final DnsMessage.WireRecord a,
                                               final DnsMessage.WireRecord b) {
        return a.type() == b.type() && (a.rrclass() & CLASS_MASK) == (b.rrclass() & CLASS_MASK);
    }

    /**
     * Section 8.2.1: sort both lists, then compare them record by record
     * until one differs; if one list runs out first, the longer wins.
     *
     * @return more than 0 if ours wins, less than 0 if theirs does, and 0
     *     if they are identical, which section 8.2.1 says is no conflict
     */
    static int compareForTiebreak(final List<DnsMessage.WireRecord> ours,
                                  final List<DnsMessage.WireRecord> theirs) {
        List<DnsMessage.WireRecord> sortedOurs = new ArrayList<>(ours);
        List<DnsMessage.WireRecord> sortedTheirs = new ArrayList<>(theirs);
        sortedOurs.sort(TIEBREAK_ORDER);
        sortedTheirs.sort(TIEBREAK_ORDER);

        int shorter = Math.min(sortedOurs.size(), sortedTheirs.size());
        for (int i = 0; i < shorter; i++) {
            int difference = TIEBREAK_ORDER.compare(sortedOurs.get(i), sortedTheirs.get(i));
            if (0 != difference) {
                return difference;
            }
        }
        return Integer.compare(sortedOurs.size(), sortedTheirs.size());
    }

    // ---- names ----

    /** Builds our records, and a responder for them, from the current names. */
    private void useNames() {
        records = MdnsRecords.forHost(name, addresses, service);
        responder = new MdnsResponder(records);
    }

    /**
     * Section 9 suggests adding a number: "lab3.cs.local" becomes
     * "lab3-2.cs.local".  The first label is shortened if need be, since a
     * label may be at most 63 bytes long.
     */
    static String numberedName(final String hostName, final int number) {
        int dot = hostName.indexOf('.');
        String label = hostName.substring(0, dot);
        String suffix = "-" + number;
        if (label.length() + suffix.length() > MAX_LABEL_LENGTH) {
            label = label.substring(0, MAX_LABEL_LENGTH - suffix.length());
        }
        return label + suffix + hostName.substring(dot);
    }

    // ---- sending and timing ----

    /** Runs step after delayMillis, unless probing has started over, or we've stopped, by then. */
    private void later(final long delayMillis, final Runnable step) {
        int scheduledIn = generation;
        timer.after(delayMillis, () -> {
            if (scheduledIn == generation && State.STOPPED != state) {
                step.run();
            }
        });
    }

    private void unicast(final byte[] message, final InetSocketAddress to) {
        try {
            link.sendUnicast(message, to);
        } catch (IOException e) {
            logger.warn("Couldn't send a reply: {}", e.getMessage());
        }
    }

    private void multicast(final byte[] message) {
        try {
            link.sendMulticast(message);
        } catch (IOException e) {
            logger.warn("Couldn't send to the link: {}", e.getMessage());
        }
    }
}
