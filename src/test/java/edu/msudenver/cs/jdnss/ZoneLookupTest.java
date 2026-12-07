package edu.msudenver.cs.jdnss;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

/**
 * Finding the zone and the records a question is about: names match
 * whatever their case, and a zone holds only names that end in its whole
 * name.
 */
public class ZoneLookupTest {
    private static final int TYPE_A = 1;

    private ServedZones served;

    @Before
    public void setUp() throws Exception {
        served = new ServedZones();
        served.add("example.com", String.join("\n",
                "$ORIGIN example.com.",
                "$TTL 3600",
                "@    IN SOA ns1.example.com. hostmaster.example.com. ( 1 7200 3600 1209600 300 )",
                "@    IN NS  ns1.example.com.",
                "ns1  IN A   192.0.2.53",
                "Mixed.Case IN A 192.0.2.7",
                "www  IN A   192.0.2.1"));
    }

    @After
    public void tearDown() throws Exception {
        served.restore();
    }

    @Test
    public void aNameMatchesWhateverItsCase() throws Exception {
        // RFC 4343: WWW.Example.COM and www.example.com are the same name.
        DnsMessage reply = ServedZones.ask("WWW.Example.COM", TYPE_A);

        Assert.assertEquals(0, reply.rcode());
        Assert.assertEquals(1, reply.answers().size());
    }

    @Test
    public void aNameWrittenInMixedCaseInTheZoneMatchesToo() throws Exception {
        Assert.assertEquals(1, ServedZones.ask("mixed.case.example.com", TYPE_A).answers().size());
    }

    @Test
    public void aNameThatOnlyEndsInTheSameLettersIsNotInTheZone() throws Exception {
        // badexample.com isn't below example.com: it's not ours to answer for.
        DnsMessage reply = ServedZones.ask("badexample.com", TYPE_A);

        Assert.assertEquals(ErrorCodes.REFUSED.getCode(), reply.rcode());
    }
}
