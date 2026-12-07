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
        byte[] question = new WireBytes().header(0x1234, 0, 1, 0, 0, 0)
                .name(name).u16(type).u16(1).toByteArray();
        Query query = new Query(question);
        query.parseQueries("192.0.2.99");
        return DnsMessage.parse(new Response(query, true).getBytes());
    }

    /**
     * Ask one question as a validating resolver does: with an OPT record
     * (RFC 6891) whose DO bit asks for the DNSSEC records (RFC 3225).
     */
    static DnsMessage askWithDnssec(final String name, final int type) throws Exception {
        final int typeOpt = 41;
        final int payloadSize = 1232;
        final long doBit = 0x8000;
        byte[] question = new WireBytes().header(0x1234, 0, 1, 0, 0, 1)
                .name(name).u16(type).u16(1)
                .u8(0).u16(typeOpt).u16(payloadSize).u32(doBit).u16(0)
                .toByteArray();
        Query query = new Query(question);
        query.parseQueries("192.0.2.99");
        return DnsMessage.parse(new Response(query, true).getBytes());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Zone> liveZones() throws Exception {
        Field field = JDNSS.class.getDeclaredField("bindZones");
        field.setAccessible(true);
        return (Map<String, Zone>) field.get(null);
    }
}
