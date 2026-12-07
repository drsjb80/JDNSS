package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.Optional;

/** Reading zones and their records from a JDBC database (here, SQLite). */
public class ZoneDatabaseTest {
    private ZoneDatabase database;

    @Before
    public void setUp() throws Exception {
        database = new ZoneDatabase(TestDatabase.create(), null, new Secret(null));
    }

    private DBZone zoneFor(final String name) {
        final Optional<DBZone> zone = database.findZone(name);
        Assert.assertTrue("no zone for " + name, zone.isPresent());
        return zone.get();
    }

    @Test
    public void findsTheZoneNearestTheName() {
        Assert.assertEquals("lab.example.com", zoneFor("host.lab.example.com").getName());
        Assert.assertEquals("example.com", zoneFor("www.example.com").getName());
    }

    @Test
    public void findsAZoneByItsOwnName() {
        Assert.assertEquals("example.com", zoneFor("example.com").getName());
    }

    @Test
    public void findsAZoneWhateverTheCaseOfTheName() {
        Assert.assertEquals("example.com", zoneFor("WWW.Example.COM").getName());
    }

    @Test
    public void findsNoZoneForANameItDoesNotServe() {
        Assert.assertTrue(database.findZone("www.example.org").isEmpty());
        // A zone matches whole labels only: notexample.com isn't in example.com.
        Assert.assertTrue(database.findZone("notexample.com").isEmpty());
    }

    @Test
    public void readsEveryRecordOfATypeAtAName() {
        List<RR> records = zoneFor("www.example.com").get(RRCode.A, "www.example.com");
        Assert.assertEquals(List.of(new ARR("www.example.com", 3600, "192.0.2.1"),
                new ARR("www.example.com", 3600, "192.0.2.2")), records);
    }

    @Test
    public void matchesRecordNamesWhateverTheirCase() {
        Assert.assertEquals(2, zoneFor("www.example.com").get(RRCode.A, "WWW.EXAMPLE.com").size());
    }

    @Test
    public void readsNothingForATypeTheNameDoesNotHave() {
        Assert.assertTrue(zoneFor("www.example.com").get(RRCode.MX, "www.example.com").isEmpty());
    }

    @Test
    public void readsAnMxRecordsPreference() {
        Assert.assertEquals(List.of(new MXRR("example.com", 3600, "mail.example.com", 10)),
                zoneFor("example.com").get(RRCode.MX, "example.com"));
    }

    @Test
    public void readsAnSoaRecordsFields() {
        Assert.assertEquals(List.of(new SOARR("example.com", "ns1.example.com",
                        "hostmaster.example.com", 2026120701, 7200, 3600, 1209600, 300, 3600)),
                zoneFor("example.com").get(RRCode.SOA, "example.com"));
    }

    @Test
    public void marksAMissingTtlSoTheSoaMinimumIsUsed() {
        List<RR> records = zoneFor("mail.example.com").get(RRCode.A, "mail.example.com");
        Assert.assertEquals(RR.NO_TTL, records.get(0).ttl());
    }

    @Test
    public void aDatabaseThatCannotBeReachedIsAnError() {
        // No driver handles this URL, so no connection can be made.
        ZoneDatabase unreachable = new ZoneDatabase("jdbc:no-such-database:zones", null, new Secret(null));
        Assert.assertThrows(ZoneDatabaseException.class, unreachable::checkConnection);
        Assert.assertThrows(ZoneDatabaseException.class, () -> unreachable.findZone("example.com"));
    }

    @Test
    public void thePasswordIsNotInTheDescription() {
        ZoneDatabase withPassword = new ZoneDatabase("jdbc:sqlite::memory:", "jdnss", new Secret("s3cret-pass"));
        Assert.assertFalse(withPassword.toString().contains("s3cret-pass"));
    }
}
