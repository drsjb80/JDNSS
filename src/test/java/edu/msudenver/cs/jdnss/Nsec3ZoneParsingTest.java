package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;

/**
 * Reading NSEC3 and NSEC3PARAM records (RFC 5155 sections 3.3 and 4.3) as
 * BIND's dnssec-signzone writes them, one per line (-O full) or in its
 * default layout, and putting them on the wire.
 */
public class Nsec3ZoneParsingTest {
    private static final String SOA =
            "example.com. 3600 IN SOA ns1.example.com. hostmaster.example.com. 1 7200 3600 1209600 300";

    private static final String ONE_LINE = String.join("\n", SOA,
            "example.com. 0 IN NSEC3PARAM 1 0 5 AABBCCDD",
            "2FPRMI18J0U08A3TSBCLSU31OOG3B2GQ.example.com. 300 IN NSEC3 1 1 5 AABBCCDD "
                    + "CQJODU156G60OGPAA0IP9BQD8CPHKSJ2",
            "CQJODU156G60OGPAA0IP9BQD8CPHKSJ2.example.com. 300 IN NSEC3 1 1 5 AABBCCDD "
                    + "CS4PRC345L5G5FVTCQ70MD9G1HG2I88L A RRSIG",
            "www.example.com. 3600 IN A 192.0.2.1");

    private static final String MULTI_LINE = String.join("\n", SOA,
            "\t\t\t0\tNSEC3PARAM 1 0 5 AABBCCDD",
            "2FPRMI18J0U08A3TSBCLSU31OOG3B2GQ.example.com. 300 IN NSEC3 1 1 5 AABBCCDD (",
            "\t\t\t\t\tCQJODU156G60OGPAA0IP9BQD8CPHKSJ2 )",
            "CQJODU156G60OGPAA0IP9BQD8CPHKSJ2.example.com. 300 IN NSEC3 1 1 5 AABBCCDD (",
            "\t\t\t\t\tCS4PRC345L5G5FVTCQ70MD9G1HG2I88L",
            "\t\t\t\t\tA RRSIG )",
            "www.example.com. 3600 IN A 192.0.2.1");

    private static BindZone parse(final String text) throws Exception {
        BindZone zone = new BindZone("example.com");
        new Parser(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), zone, null).RRs();
        return zone;
    }

    private static NSEC3RR nsec3(final BindZone zone, final String name) {
        List<RR> records = zone.get(RRCode.NSEC3, name);
        Assert.assertEquals(name, 1, records.size());
        return (NSEC3RR) records.get(0);
    }

    private static void assertWholeZone(final BindZone zone) {
        List<RR> params = zone.get(RRCode.NSEC3PARAM, "example.com");
        Assert.assertEquals(1, params.size());
        NSEC3PARAMRR param = (NSEC3PARAMRR) params.get(0);
        Assert.assertEquals(1, param.getHashAlgorithm());
        Assert.assertEquals(0, param.getFlags());
        Assert.assertEquals(5, param.getIterations());
        Assert.assertEquals("AABBCCDD", param.getSalt());

        NSEC3RR first = nsec3(zone, "2FPRMI18J0U08A3TSBCLSU31OOG3B2GQ.example.com");
        Assert.assertEquals(1, first.getHashAlgorithm());
        Assert.assertTrue("opt-out", first.isOptOut());
        Assert.assertEquals(5, first.getIterations());
        Assert.assertEquals("AABBCCDD", first.getSalt());
        Assert.assertEquals("CQJODU156G60OGPAA0IP9BQD8CPHKSJ2", first.getNextHashedOwnerName());
        Assert.assertTrue("an empty non-terminal has no types", first.getTypes().isEmpty());

        NSEC3RR second = nsec3(zone, "CQJODU156G60OGPAA0IP9BQD8CPHKSJ2.example.com");
        Assert.assertEquals(EnumSet.of(RRCode.A, RRCode.RRSIG), second.getTypes());

        Assert.assertEquals("the record after them", 1, zone.get(RRCode.A, "www.example.com").size());
    }

    @Test
    public void aZoneWithOneRecordPerLineIsRead() throws Exception {
        assertWholeZone(parse(ONE_LINE));
    }

    @Test
    public void aZoneWithDataInParenthesesIsRead() throws Exception {
        assertWholeZone(parse(MULTI_LINE));
    }

    @Test
    public void aDashMeansNoSalt() throws Exception {
        BindZone zone = parse(String.join("\n", SOA,
                "example.com. 0 IN NSEC3PARAM 1 0 0 -",
                "ONIB9MGUB9H0RML3CDF5BGRJ59DKJHVK.example.com. 300 IN NSEC3 1 0 0 - "
                        + "23UKUDRC0IU3C2EIN88E1GK7Q3SSSS3R NS SOA MX RRSIG DNSKEY NSEC3PARAM"));

        Assert.assertEquals("", ((NSEC3PARAMRR) zone.get(RRCode.NSEC3PARAM, "example.com").get(0)).getSalt());
        NSEC3RR nsec3 = nsec3(zone, "ONIB9MGUB9H0RML3CDF5BGRJ59DKJHVK.example.com");
        Assert.assertEquals("", nsec3.getSalt());
        Assert.assertFalse(nsec3.isOptOut());
        Assert.assertEquals(EnumSet.of(RRCode.NS, RRCode.SOA, RRCode.MX, RRCode.RRSIG,
                RRCode.DNSKEY, RRCode.NSEC3PARAM), nsec3.getTypes());
    }

    @Test
    public void aSaltThatIsNotHexIsNotLoaded() throws Exception {
        BindZone zone = parse(String.join("\n", SOA, "example.com. 0 IN NSEC3PARAM 1 0 0 SALTY"));

        Assert.assertTrue(zone.get(RRCode.NSEC3PARAM, "example.com").isEmpty());
    }

    @Test
    public void aNextHashThatIsNotBase32HexIsNotLoaded() throws Exception {
        BindZone zone = parse(String.join("\n", SOA,
                "ONIB9MGUB9H0RML3CDF5BGRJ59DKJHVK.example.com. 300 IN NSEC3 1 0 0 - WXYZ A"));

        Assert.assertTrue(zone.get(RRCode.NSEC3, "ONIB9MGUB9H0RML3CDF5BGRJ59DKJHVK.example.com").isEmpty());
    }

    @Test
    public void anNsec3GoesOnTheWireAsRfc5155Says() {
        // Algorithm, flags, iterations (2 bytes), the salt's length and the
        // salt, the hash's length and the hash, then the types (section 3.2).
        NSEC3RR nsec3 = new NSEC3RR("x.example.com", 300, 1, 1, 5, "AABBCCDD",
                "CQJODU156G60OGPAA0IP9BQD8CPHKSJ2", EnumSet.of(RRCode.A, RRCode.RRSIG));

        byte[] hash = Base32Hex.decode("CQJODU156G60OGPAA0IP9BQD8CPHKSJ2");
        String expected = "01" + "01" + "0005" + "04" + "aabbccdd" + "14"
                + HexFormat.of().formatHex(hash) + "0006" + "400000000002";
        Assert.assertEquals(expected, HexFormat.of().formatHex(nsec3.getBytes()));
    }

    @Test
    public void anNsec3ParamGoesOnTheWireAsRfc5155Says() {
        // Algorithm, flags, iterations (2 bytes), then the salt's length and the salt.
        Assert.assertEquals("01000005" + "04aabbccdd", HexFormat.of().formatHex(
                new NSEC3PARAMRR("example.com", 0, 1, 0, 5, "AABBCCDD").getBytes()));
        Assert.assertEquals("01000000" + "00", HexFormat.of().formatHex(
                new NSEC3PARAMRR("example.com", 0, 1, 0, 0, "").getBytes()));
    }
}
