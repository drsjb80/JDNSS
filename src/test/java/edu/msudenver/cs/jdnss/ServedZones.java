package edu.msudenver.cs.jdnss;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Zones for a test to ask questions of, read from text the way zone files
 * are, and the zones JDNSS was serving put back afterwards.  Use one per
 * test: make it in a @Before method and call restore() in an @After one.
 */
final class ServedZones {
    private final Map<String, Zone> original;

    ServedZones() throws Exception {
        original = new HashMap<>(liveZones());
        liveZones().clear();
    }

    /** Serve a zone, given the text of its zone file. */
    void add(final String zoneName, final String zoneText) throws Exception {
        BindZone zone = new BindZone(zoneName);
        new Parser(new ByteArrayInputStream(zoneText.getBytes(StandardCharsets.UTF_8)), zone, null)
                .RRs();
        liveZones().put(zone.getName(), zone);
    }

    /** Serve zone files, each named for its zone, as JDNSS does. */
    void addFiles(final File... files) throws Exception {
        String[] paths = new String[files.length];
        for (int i = 0; i < files.length; i++) {
            paths[i] = files[i].getPath();
        }
        JDNSS.loadAdditionalZones(paths, new JDNSS.RuntimeConfig("a test secret, unused", paths,
                false, false));
    }

    void restore() throws Exception {
        liveZones().clear();
        liveZones().putAll(original);
    }

    /** Ask one question, as over UDP with no EDNS, and read the reply. */
    static DnsMessage ask(final String name, final int type) throws Exception {
        return ask(name, type, null, false, true);
    }

    /**
     * Ask one question as a validating resolver does: with an OPT record
     * (RFC 6891) whose DO bit asks for the DNSSEC records (RFC 3225).
     */
    static DnsMessage askWithDnssec(final String name, final int type) throws Exception {
        return ask(name, type, new Edns(0, 1232, true), false, true);
    }

    /** What goes in the OPT record of a question (RFC 6891 section 6.1.2). */
    record Edns(int version, int payloadSize, boolean dnssecOk) { }

    /**
     * Ask one question, with an OPT record if {@code edns} isn't null, and
     * with "recursion desired" set or not, over UDP (where the reply may be
     * truncated) or TCP.
     */
    static DnsMessage ask(final String name, final int type, final Edns edns,
                          final boolean recursionDesired, final boolean udp) throws Exception {
        final int typeOpt = 41;
        final int rd = 0x0100;
        final long doBit = 0x8000;
        WireBytes question = new WireBytes()
                .header(0x1234, recursionDesired ? rd : 0, 1, 0, 0, null == edns ? 0 : 1)
                .name(name).u16(type).u16(1);
        if (null != edns) {
            // The OPT's TTL field: extended RCODE, version, then the flags.
            long ttl = (long) edns.version() << 16 | (edns.dnssecOk() ? doBit : 0);
            question.u8(0).u16(typeOpt).u16(edns.payloadSize()).u32(ttl).u16(0);
        }
        Query query = new Query(question.toByteArray());
        query.parseQueries("192.0.2.99");
        return DnsMessage.parse(new Response(query, udp).getBytes());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Zone> liveZones() throws Exception {
        Field field = JDNSS.class.getDeclaredField("bindZones");
        field.setAccessible(true);
        return (Map<String, Zone>) field.get(null);
    }
}
