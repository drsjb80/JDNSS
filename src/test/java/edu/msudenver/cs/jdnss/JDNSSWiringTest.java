package edu.msudenver.cs.jdnss;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class JDNSSWiringTest {
    private Map<String, Zone> originalZones;
    private Object originalDbConnection;

    @Before
    public void setUp() throws Exception {
        originalZones = new HashMap<>(getBindZones());
        originalDbConnection = getDbConnection();
    }

    @After
    public void tearDown() throws Exception {
        Map<String, Zone> liveZones = getBindZones();
        liveZones.clear();
        liveZones.putAll(originalZones);

        setDbConnection(originalDbConnection);
    }

    private static List<String> listenersFor(final String... commandLine) {
        return ServerSettings.fromMutable(JDNSS.parseCommandLineArgs(commandLine)).listeners();
    }

    @Test
    public void givenListenersReplaceTheDefaults() {
        Assert.assertEquals(List.of("UDP@127.0.0.1@5300"),
                listenersFor("--IPaddresses=UDP@127.0.0.1@5300"));
    }

    @Test
    public void givenListenersWithOneDashReplaceTheDefaults() {
        Assert.assertEquals(List.of("TCP@127.0.0.1@53"), listenersFor("-IPaddresses=TCP@127.0.0.1@53"));
    }

    @Test
    public void repeatedListenersAreAllKept() {
        Assert.assertEquals(List.of("UDP@127.0.0.1@5300", "TCP@127.0.0.1@5300"),
                listenersFor("--IPaddresses=UDP@127.0.0.1@5300", "--IPaddresses=TCP@127.0.0.1@5300"));
    }

    @Test
    public void withoutListenersTheDefaultsAreUsed() {
        Assert.assertEquals(List.of("TLS@0.0.0.0@853", "TCP@0.0.0.0@53", "UDP@0.0.0.0@53"),
                listenersFor("--threads=4"));
    }

    @Test
    public void deriveZoneNameForAdditionalFileMapsReverseDbName() {
        String zoneName = JDNSS.deriveZoneNameForAdditionalFile("/tmp/192.168.1.db");

        Assert.assertEquals("1.168.192.in-addr.arpa", zoneName);
    }

    @Test
    public void uncaughtExceptionHandlerWritesExpectedPrefix() {
        Thread.UncaughtExceptionHandler handler = JDNSS.createUncaughtExceptionHandler();

        PrintStream originalErr = System.err;
        ByteArrayOutputStream errBuffer = new ByteArrayOutputStream();
        try {
            System.setErr(new PrintStream(errBuffer));
            handler.uncaughtException(new Thread("wire-test"), new RuntimeException("boom"));
        } finally {
            System.setErr(originalErr);
        }

        String text = errBuffer.toString();
        Assert.assertTrue(text.contains("Exception in thread \"wire-test"));
        Assert.assertTrue(text.contains("boom"));
    }

    @Test
    public void hasConfiguredZoneSourceTrueWhenBindZonesPresent() throws Exception {
        Map<String, Zone> liveZones = getBindZones();
        liveZones.clear();
        liveZones.put("test.com", new BindZone("test.com"));
        setDbConnection(null);

        Assert.assertTrue(JDNSS.hasConfiguredZoneSource());
    }

    @Test
    public void hasConfiguredZoneSourceTrueWhenDbConnectionPresent() throws Exception {
        Map<String, Zone> liveZones = getBindZones();
        liveZones.clear();
        setDbConnection(new DBConnection("java.lang.String", "", "", ""));

        Assert.assertTrue(JDNSS.hasConfiguredZoneSource());
    }

    @Test
    public void hasConfiguredZoneSourceFalseWhenNoSourcesPresent() throws Exception {
        Map<String, Zone> liveZones = getBindZones();
        liveZones.clear();
        setDbConnection(null);

        Assert.assertFalse(JDNSS.hasConfiguredZoneSource());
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
