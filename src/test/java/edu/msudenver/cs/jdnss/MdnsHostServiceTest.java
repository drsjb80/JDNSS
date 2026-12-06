package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;

/**
 * A host that advertises a service (RFC 6763): its instance name is probed
 * for, claimed, defended and renamed alongside the host name, but on its
 * own.  MdnsHostTest covers a host on its own.
 */
public class MdnsHostServiceTest {
    private static final int TYPE_A = 1;
    private static final int TYPE_PTR = 12;
    private static final int TYPE_TXT = 16;
    private static final int TYPE_SRV = 33;
    private static final int TYPE_ANY = 255;
    private static final int CLASS_IN = 1;
    private static final int QU = 0x8000;
    private static final int CACHE_FLUSH = 0x8000;

    private static final String INSTANCE = "Lab Web._http._tcp.local";
    private static final InetAddress OUR_ADDRESS = IpLiteral.parse("192.168.1.50");
    private static final InetSocketAddress NEIGHBOR =
            new InetSocketAddress(IpLiteral.parse("192.168.1.7"), MdnsResponder.MDNS_PORT);

    private final FakeMdnsTimer timer = new FakeMdnsTimer();
    private final FakeMdnsLink link = new FakeMdnsLink();
    private final List<String> told = new ArrayList<>();
    // "Random" numbers are always 0, so probe times are exact.
    private final MdnsHost host = new MdnsHost("jdnss.local",
            new DnssdService("Lab Web", "_http._tcp", 8080, List.of("path=/")),
            List.of(OUR_ADDRESS), address -> true, link, timer, bound -> 0, told::add);

    // ---- helpers ----

    private DnsMessage lastMulticast() throws Exception {
        return DnsMessage.parse(link.multicasts.get(link.multicasts.size() - 1));
    }

    private void receive(final byte[] packet) {
        host.receive(new MdnsLink.Received(packet, NEIGHBOR));
    }

    /** Another host's response: one record, with the given type, class and data. */
    private static byte[] responseFor(final String name, final int type, final int rrclass,
                                      final byte[] rdata) {
        return new WireBytes().header(0, 0x8400, 0, 1, 0, 0)
                .name(name).u16(type).u16(rrclass).u32(120)
                .u16(rdata.length).bytes(rdata).toByteArray();
    }

    /** Another host's probe for our instance name, proposing one TXT record. */
    private static byte[] probeForInstance(final byte[] txt) {
        return new WireBytes().header(0, 0, 1, 0, 1, 0)
                .name(INSTANCE).u16(TYPE_ANY).u16(CLASS_IN | QU)
                .name(INSTANCE).u16(TYPE_TXT).u16(CLASS_IN).u32(4500).u16(txt.length).bytes(txt)
                .toByteArray();
    }

    private static List<Integer> typesOf(final List<DnsMessage.WireRecord> records) {
        List<Integer> types = new ArrayList<>();
        for (DnsMessage.WireRecord record : records) {
            types.add(record.type());
        }
        return types;
    }

    private void claimTheNames() {
        host.start();
        timer.advance(750);
    }

    // ---- probing ----

    @Test
    public void oneProbeAsksAboutBothNames() throws Exception {
        // Section 8.1: all of a host's names in one probe.
        host.start();
        timer.advance(0);

        DnsMessage probe = lastMulticast();

        Assert.assertEquals(2, probe.questions().size());
        Assert.assertEquals("jdnss.local", WireNames.toText(probe.questions().get(0).name()));
        Assert.assertEquals("Lab\\032Web._http._tcp.local",
                WireNames.toText(probe.questions().get(1).name()));
    }

    @Test
    public void aProbeProposesOnlyTheRecordsThatAreOursAlone() throws Exception {
        // The shared browse pointers aren't ours to claim.
        host.start();
        timer.advance(0);

        Assert.assertEquals(List.of(TYPE_A, TYPE_SRV, TYPE_TXT),
                typesOf(lastMulticast().authorities()));
    }

    @Test
    public void bothNamesAreClaimedAndThePersonIsTold() {
        claimTheNames();

        Assert.assertTrue(host.ownsName());
        Assert.assertEquals(List.of("jdnss.local is ours", INSTANCE + " is ours"), told);
    }

    @Test
    public void theAnnouncementIncludesTheBrowsePointers() throws Exception {
        claimTheNames();

        Assert.assertEquals(List.of(TYPE_A, TYPE_SRV, TYPE_TXT, TYPE_PTR, TYPE_PTR),
                typesOf(lastMulticast().answers()));
    }

    @Test
    public void goodbyesIncludeTheBrowsePointers() throws Exception {
        claimTheNames();
        host.stop();

        DnsMessage goodbye = lastMulticast();
        Assert.assertEquals(List.of(TYPE_A, TYPE_SRV, TYPE_TXT, TYPE_PTR, TYPE_PTR),
                typesOf(goodbye.answers()));
        Assert.assertEquals(0, goodbye.answers().get(3).ttl());
    }

    // ---- conflicts (section 9) ----

    @Test
    public void aTakenInstanceNameIsRenamedAndTheHostNameKept() {
        host.start();
        timer.advance(0);
        receive(responseFor(INSTANCE, TYPE_TXT, CLASS_IN | CACHE_FLUSH, new byte[] {1, 'x'}));

        Assert.assertEquals("Lab Web (2)", host.service().instance());
        Assert.assertEquals("jdnss.local", host.name());
        Assert.assertEquals(List.of(INSTANCE + " is in use: trying Lab Web (2)._http._tcp.local"),
                told);
    }

    @Test
    public void aTakenHostNameIsRenamedAndTheInstanceNameKept() {
        host.start();
        timer.advance(0);
        receive(responseFor("jdnss.local", TYPE_A, CLASS_IN | CACHE_FLUSH,
                new byte[] {10, 0, 0, 9}));

        Assert.assertEquals("jdnss-2.local", host.name());
        Assert.assertEquals("Lab Web", host.service().instance());
    }

    @Test
    public void theRenamedInstanceIsProbedFor() throws Exception {
        host.start();
        timer.advance(0);
        receive(responseFor(INSTANCE, TYPE_TXT, CLASS_IN | CACHE_FLUSH, new byte[] {1, 'x'}));
        timer.advance(0);

        Assert.assertEquals("Lab\\032Web\\032(2)._http._tcp.local",
                WireNames.toText(lastMulticast().questions().get(1).name()));
    }

    @Test
    public void anotherHostsBrowsePointerIsNoConflict() {
        // Any number of hosts may offer _http._tcp.
        claimTheNames();
        byte[] theirInstance = new WireBytes().name("Other._http._tcp.local").toByteArray();
        receive(responseFor("_http._tcp.local", TYPE_PTR, CLASS_IN, theirInstance));

        Assert.assertTrue(host.ownsName());
    }

    @Test
    public void anotherHostAnsweringForOurInstanceMeansProbingAgain() {
        claimTheNames();
        receive(responseFor(INSTANCE, TYPE_TXT, CLASS_IN | CACHE_FLUSH, new byte[] {1, 'x'}));

        Assert.assertFalse(host.ownsName());
    }

    // ---- simultaneous probes (section 8.2) ----

    @Test
    public void losingTheTiebreakForTheInstanceMeansWaitingASecond() {
        host.start();
        timer.advance(0);
        // Their TXT data begins with 7, ours ("path=/") with 6: theirs is greater.
        receive(probeForInstance(new byte[] {7, 'p', 'a', 't', 'h', '=', 'x'}));
        timer.advance(750);
        Assert.assertFalse(host.ownsName());

        timer.advance(1000);
        Assert.assertTrue(host.ownsName());
    }

    @Test
    public void winningTheTiebreakForTheInstanceChangesNothing() {
        host.start();
        timer.advance(0);
        receive(probeForInstance(new byte[] {0}));
        timer.advance(750);

        Assert.assertTrue(host.ownsName());
    }
}
