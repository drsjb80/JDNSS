package edu.msudenver.cs.jdnss;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** JDNSS.loadZones: reading the zone files the settings name. */
public class JDNSSLoadZonesTest {
    private Map<String, Zone> originalZones;
    private Object originalDbConnection;

    @Before
    public void setUp() throws Exception {
        originalZones = new HashMap<>(getBindZones());
        originalDbConnection = getDbConnection();

        getBindZones().clear();
        setDbConnection(null);
    }

    @After
    public void tearDown() throws Exception {
        Map<String, Zone> liveZones = getBindZones();
        liveZones.clear();
        liveZones.putAll(originalZones);

        setDbConnection(originalDbConnection);
    }

    /** Settings that serve just these zone files. */
    private static ServerSettings serving(final String... zoneFiles) {
        JdnssArgs args = new JdnssArgs();
        args.additional = zoneFiles;
        return ServerSettings.fromMutable(args);
    }

    @Test
    public void loadsAZoneFile() throws Exception {
        Path zoneFile = Files.createTempFile("jdnss-load", ".db");
        Files.writeString(zoneFile,
                String.join("\n",
                        "$ORIGIN test.com.",
                        "$TTL 300",
                        "@ IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 3600 )",
                        "@ IN NS ns1.test.com.",
                        "www A 192.168.1.2"),
                StandardCharsets.UTF_8);

        try {
            JDNSS.loadZones(serving(zoneFile.toString()));

            Zone zone = JDNSS.getZone("www.test.com");
            Assert.assertFalse(zone.isEmpty());
            Assert.assertEquals("test.com", zone.getName());
            Assert.assertEquals(1, zone.get(RRCode.A, "www.test.com").size());
        } finally {
            Files.deleteIfExists(zoneFile);
        }
    }

    @Test
    public void skipsAMissingZoneFile() throws Exception {
        JDNSS.loadZones(serving("/tmp/jdnss-file-does-not-exist.db"));

        Assert.assertTrue(getBindZones().isEmpty());
    }

    @Test
    public void treatsANumericDotDbFileAsAReverseZone() throws Exception {
        Path tempDirectory = Files.createTempDirectory("jdnss-reverse");
        Path zoneFile = tempDirectory.resolve("192.168.1.db");
        Files.writeString(zoneFile,
                String.join("\n",
                        "$TTL 300",
                        "@ IN SOA ns1.example.com. hostmaster.example.com. ( 1 7200 3600 1209600 3600 )",
                        "@ IN NS ns1.example.com.",
                        "1 IN PTR host.example.com."),
                StandardCharsets.UTF_8);

        try {
            JDNSS.loadZones(serving(zoneFile.toString()));

            Zone zone = JDNSS.getZone("1.168.192.in-addr.arpa");
            Assert.assertFalse(zone.isEmpty());
            Assert.assertEquals("1.168.192.in-addr.arpa", zone.getName());
        } finally {
            Files.deleteIfExists(zoneFile);
            Files.deleteIfExists(tempDirectory);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Zone> getBindZones() throws Exception {
        Field bindZonesField = JDNSS.class.getDeclaredField("bindZones");
        bindZonesField.setAccessible(true);
        return (Map<String, Zone>) bindZonesField.get(null);
    }

    private static Object getDbConnection() throws Exception {
        Field dbConnectionField = JDNSS.class.getDeclaredField("DBConnection");
        dbConnectionField.setAccessible(true);
        return dbConnectionField.get(null);
    }

    private static void setDbConnection(final Object dbConnectionValue) throws Exception {
        Field dbConnectionField = JDNSS.class.getDeclaredField("DBConnection");
        dbConnectionField.setAccessible(true);
        dbConnectionField.set(null, dbConnectionValue);
    }
}
