package edu.msudenver.cs.jdnss;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

/** JDNSS answering from zones in a database, as --DBURL sets up. */
public class DatabaseZonesTest {
    private static final int TYPE_A = 1;
    private static final int TYPE_SOA = 6;
    private static final int NXDOMAIN = 3;

    private ServedZones served;

    @Before
    public void setUp() throws Exception {
        served = new ServedZones();
        JDNSS.loadZones(settingsWithDatabase(TestDatabase.create()));
    }

    @After
    public void tearDown() throws Exception {
        JDNSS.loadZones(settingsWithDatabase(null));
        served.restore();
    }

    private static ServerSettings settingsWithDatabase(final String url) {
        JdnssArgs args = new JdnssArgs();
        args.DBURL = url;
        return ServerSettings.fromMutable(args);
    }

    @Test
    public void aDatabaseIsAZoneSource() {
        Assert.assertTrue(JDNSS.hasConfiguredZoneSource());
    }

    @Test
    public void answersFromTheDatabaseWhateverTheCaseOfTheQuestion() throws Exception {
        DnsMessage reply = ServedZones.ask("WWW.Example.COM", TYPE_A);
        Assert.assertEquals(0, reply.rcode());
        Assert.assertTrue("authoritative", reply.isAuthoritative());
        Assert.assertEquals(2, reply.answers().size());
    }

    @Test
    public void answersFromTheZoneNearestTheName() throws Exception {
        DnsMessage reply = ServedZones.ask("host.lab.example.com", TYPE_A);
        Assert.assertEquals(1, reply.answers().size());
    }

    @Test
    public void sendsAMissingTtlAsTheSoaMinimum() throws Exception {
        DnsMessage reply = ServedZones.ask("mail.example.com", TYPE_A);
        Assert.assertEquals(300, reply.answers().get(0).ttl());
    }

    @Test
    public void aNameNotInTheZoneIsNxdomainWithTheSoa() throws Exception {
        DnsMessage reply = ServedZones.ask("nothere.example.com", TYPE_A);
        Assert.assertEquals(NXDOMAIN, reply.rcode());
        Assert.assertEquals(TYPE_SOA, reply.authorities().get(0).type());
    }

    @Test
    public void answersTxtAndSrvQuestionsFromTheDatabase() throws Exception {
        final int typeTxt = 16;
        final int typeSrv = 33;
        Assert.assertEquals(1, ServedZones.ask("example.com", typeTxt).answers().size());
        Assert.assertEquals(1, ServedZones.ask("_sip._udp.example.com", typeSrv).answers().size());
    }

    @Test
    public void aNameWithOnlyNamesBelowItIsNoDataNotNxdomain() throws Exception {
        // _sip._udp.example.com has records, so _udp.example.com exists.
        DnsMessage reply = ServedZones.ask("_udp.example.com", TYPE_A);
        Assert.assertEquals(0, reply.rcode());
        Assert.assertTrue(reply.answers().isEmpty());
    }

    @Test
    public void aZoneFileIsUsedBeforeTheDatabase() throws Exception {
        served.add("example.com", """
                $TTL 3600
                @   IN SOA ns1.example.com. hostmaster.example.com. 1 7200 3600 1209600 300
                www IN A 10.0.0.1
                """);
        DnsMessage reply = ServedZones.ask("www.example.com", TYPE_A);
        Assert.assertEquals(1, reply.answers().size());
    }

    @Test
    public void aDatabaseThatCannotBeReachedStopsStartup() {
        Assert.assertThrows(ZoneDatabaseException.class,
                () -> JDNSS.loadZones(settingsWithDatabase("jdbc:no-such-database:zones")));
    }

    @Test
    public void aDatabaseThatFailsLaterIsAnErrorNotAnEmptyZone() throws Exception {
        String url = TestDatabase.create();
        JDNSS.loadZones(settingsWithDatabase(url));
        // SQLite opens a missing file as a new, empty database, so the
        // next lookup finds no tables.
        java.nio.file.Files.delete(java.nio.file.Path.of(url.substring("jdbc:sqlite:".length())));

        // The worker threads turn this into SERVFAIL; an empty answer would
        // tell the client, wrongly and with authority, that the name doesn't exist.
        Assert.assertThrows(ZoneDatabaseException.class,
                () -> ServedZones.ask("www.example.com", TYPE_A));
    }
}
