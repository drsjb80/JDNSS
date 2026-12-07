package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicReference;

/** How many connections and queries a ZoneDatabase uses, counted by CountingDriver. */
public class ZoneDatabaseQueriesTest {
    private ZoneDatabase database;

    @Before
    public void setUp() throws Exception {
        database = new ZoneDatabase(CountingDriver.countingUrl(TestDatabase.create()),
                null, new Secret(null));
    }

    private DBZone zoneFor(final String name) {
        return database.findZone(name).orElseThrow();
    }

    @Test
    public void aThreadReusesItsConnection() {
        zoneFor("www.example.com").get(RRCode.A, "www.example.com");
        zoneFor("mail.example.com").get(RRCode.A, "mail.example.com");
        Assert.assertEquals(1, CountingDriver.connectionsOpened());
    }

    @Test
    public void eachThreadHasItsOwnConnection() throws Exception {
        // A JDBC connection isn't safe to share between threads.
        zoneFor("www.example.com");
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread other = new Thread(() -> {
            try {
                zoneFor("www.example.com");
            } catch (Throwable t) {
                failure.set(t);
            }
        });
        other.start();
        other.join();

        Assert.assertNull(failure.get());
        Assert.assertEquals(2, CountingDriver.connectionsOpened());
    }

    @Test
    public void aConnectionThatHasGoneBadIsReplaced() throws Exception {
        zoneFor("www.example.com");
        CountingDriver.breakConnections();

        // As after a database restart: the lookup works, on a new connection.
        Assert.assertEquals(2, zoneFor("www.example.com").get(RRCode.A, "www.example.com").size());
        Assert.assertEquals(2, CountingDriver.connectionsOpened());
    }

    @Test
    public void findingAZoneIsOneQuery() {
        zoneFor("a.very.deep.name.in.lab.example.com");
        Assert.assertEquals(1, CountingDriver.queriesRun());
    }

    @Test
    public void whetherANameExistsIsOneQuery() {
        // A name that doesn't exist is the costly case: no type has records.
        DBZone zone = zoneFor("example.com");
        int before = CountingDriver.queriesRun();
        Assert.assertFalse(zone.exists("nothere.example.com"));
        Assert.assertEquals(1, CountingDriver.queriesRun() - before);
    }

    @Test
    public void aNameExistsIfItHasRecordsOrNamesBelowIt() {
        DBZone zone = zoneFor("example.com");
        Assert.assertTrue(zone.exists("WWW.Example.com"));
        // _udp.example.com has no records, but _sip._udp.example.com does.
        Assert.assertTrue(zone.exists("_udp.example.com"));
        Assert.assertFalse(zone.exists("nothere.example.com"));
    }

    @Test
    public void underscoresAndPercentsInANameMatchOnlyThemselves() {
        // In SQL's LIKE, _ matches any one character and % any run of them.
        DBZone zone = zoneFor("example.com");
        Assert.assertFalse(zone.exists("_ww.example.com"));
        Assert.assertFalse(zone.exists("%.example.com"));
    }
}
