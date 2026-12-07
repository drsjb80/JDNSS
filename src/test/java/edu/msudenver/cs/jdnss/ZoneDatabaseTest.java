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

    // Content is read as a zone file's data, so every type a zone file can
    // hold (bar DNSSEC's own) can be in a database too.

    @Test
    public void readsATxtRecordsQuotedStrings() {
        Assert.assertEquals(List.of(new TXTRR("example.com", 3600, List.of("v=spf1 -all", "second string"))),
                zoneFor("example.com").get(RRCode.TXT, "example.com"));
    }

    @Test
    public void readsAnHinfoRecord() {
        Assert.assertEquals(List.of(new HINFORR("www.example.com", 3600, "PC", "Linux")),
                zoneFor("www.example.com").get(RRCode.HINFO, "www.example.com"));
    }

    @Test
    public void readsAnSrvRecordsPriorityFromThePrioColumn() {
        Assert.assertEquals(List.of(new SRVRR("_sip._udp.example.com", 3600, 10, 5, 5060, "sip.example.com")),
                zoneFor("_sip._udp.example.com").get(RRCode.SRV, "_sip._udp.example.com"));
    }

    @Test
    public void readsAnMxRecordsPreferenceFromItsContent() {
        Assert.assertEquals(List.of(new MXRR("backup.example.com", 3600, "mail.example.com", 20)),
                zoneFor("backup.example.com").get(RRCode.MX, "backup.example.com"));
    }

    @Test
    public void readsCaaTlsaAndDsRecords() {
        DBZone zone = zoneFor("example.com");
        Assert.assertEquals(List.of(new CAARR("example.com", 3600, 0, "issue", "letsencrypt.org")),
                zone.get(RRCode.CAA, "example.com"));
        Assert.assertEquals(1, zone.get(RRCode.TLSA, "_443._tcp.www.example.com").size());
        Assert.assertEquals(1, zone.get(RRCode.DS, "child.example.com").size());
    }

    @Test
    public void readsAPtrRecordInAReverseZone() {
        DBZone zone = zoneFor("1.2.0.192.in-addr.arpa");
        Assert.assertEquals("2.0.192.in-addr.arpa", zone.getName());
        Assert.assertEquals(List.of(new PTRRR("1.2.0.192.in-addr.arpa", 3600, "www.example.com")),
                zone.get(RRCode.PTR, "1.2.0.192.in-addr.arpa"));
    }

    @Test
    public void skipsARowThatCannotBeReadAndKeepsTheRest() {
        Assert.assertEquals(List.of(new MXRR("bad.example.com", 3600, "mail.example.com", 30)),
                zoneFor("bad.example.com").get(RRCode.MX, "bad.example.com"));
    }

    @Test
    public void skipsARowWithADirective() {
        Assert.assertTrue(zoneFor("evil.example.com").get(RRCode.A, "evil.example.com").isEmpty());
    }

    @Test
    public void skipsARowOfMoreThanOneLine() {
        Assert.assertTrue(zoneFor("twolines.example.com").get(RRCode.A, "twolines.example.com").isEmpty());
    }

    @Test
    public void readsNoDnssecRecordsFromADatabase() {
        // Zones in a database aren't signed; these types aren't even asked for.
        Assert.assertTrue(zoneFor("example.com").get(RRCode.RRSIG, "example.com").isEmpty());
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
