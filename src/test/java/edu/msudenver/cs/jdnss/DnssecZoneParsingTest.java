package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

/**
 * Reading a zone signed by BIND's dnssec-signzone.  The records below are
 * its real output, in both layouts it writes: one record per line (-O full),
 * and its default, with long data in parentheses over several lines.  Both
 * are ordinary zone file syntax (RFC 1035 section 5.1).
 */
public class DnssecZoneParsingTest {
    private static final String ONE_LINE = String.join("\n",
            "example.com. 3600 IN SOA ns1.example.com. hostmaster.example.com. 2026120701 7200 3600 1209600 300",
            "example.com. 3600 IN NS ns1.example.com.",
            "example.com. 300 IN NSEC mail.example.com. NS SOA MX RRSIG NSEC DNSKEY",
            "example.com. 300 IN RRSIG NSEC 13 2 300 20270106072430 20261207072430 64661 example.com. "
                    + "73YsZaZTHpLtfqjLSqSAjOIp51HSGowxpfucYqbD4uV2nmCbpZBhI29Y VRJJ6nlNcUDiWBHAeHwMU1OBdsPWEw==",
            "example.com. 3600 IN DNSKEY 256 3 13 "
                    + "rEwpGdSTu30g8T0RedPA+LG6dgs3pyTFWtVQVzAhAWxfAq4oMkRqt7dW NXFXIP2Vh3YzbY1dbhBS/5tyhNeEFg==",
            "example.com. 3600 IN DNSKEY 257 3 13 "
                    + "3n6C/RptP/1ySygQK0fMW8E1/YOxT61IgRzNWAHl8mlhFR+EVhr0RRME R8mL8TsezEsHgOeUudyTAIw0n/KmOA==",
            "mail.example.com. 3600 IN A 192.0.2.25");

    private static final String MULTI_LINE = String.join("\n",
            "example.com.\t\t3600\tIN SOA\tns1.example.com. hostmaster.example.com. (",
            "\t\t\t\t\t2026120701 ; serial",
            "\t\t\t\t\t7200       ; refresh (2 hours)",
            "\t\t\t\t\t3600       ; retry (1 hour)",
            "\t\t\t\t\t1209600    ; expire (2 weeks)",
            "\t\t\t\t\t300        ; minimum (5 minutes)",
            "\t\t\t\t\t)",
            "\t\t\t3600\tNS\tns1.example.com.",
            "\t\t\t300\tNSEC\tmail.example.com. NS SOA MX RRSIG NSEC DNSKEY",
            "\t\t\t300\tRRSIG\tNSEC 13 2 300 (",
            "\t\t\t\t\t20270106072451 20261207072451 64661 example.com.",
            "\t\t\t\t\tFDI7s2KBpPOChPoYL7biZJrYFjyGwoIqms4k",
            "\t\t\t\t\tZSLJx6aZcx78s+qz40HvVWItfrNOhIlqXrBr",
            "\t\t\t\t\tY5eJmlmVqeVfjw== )",
            "\t\t\t3600\tDNSKEY\t256 3 13 (",
            "\t\t\t\t\trEwpGdSTu30g8T0RedPA+LG6dgs3pyTFWtVQ",
            "\t\t\t\t\tVzAhAWxfAq4oMkRqt7dWNXFXIP2Vh3YzbY1d",
            "\t\t\t\t\tbhBS/5tyhNeEFg==",
            "\t\t\t\t\t) ; ZSK; alg = ECDSAP256SHA256 ; key id = 64661",
            "\t\t\t3600\tDNSKEY\t257 3 13 (",
            "\t\t\t\t\t3n6C/RptP/1ySygQK0fMW8E1/YOxT61IgRzN",
            "\t\t\t\t\tWAHl8mlhFR+EVhr0RRMER8mL8TsezEsHgOeU",
            "\t\t\t\t\tudyTAIw0n/KmOA==",
            "\t\t\t\t\t) ; KSK; alg = ECDSAP256SHA256 ; key id = 31102",
            "mail.example.com.\t3600\tIN A\t192.0.2.25");

    private static BindZone parse(final String text) throws Exception {
        BindZone zone = new BindZone("example.com");
        new Parser(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), zone, null).RRs();
        return zone;
    }

    private static void assertWholeZone(final BindZone zone) {
        Assert.assertEquals("SOA", 1, zone.get(RRCode.SOA, "example.com").size());
        Assert.assertEquals("NS", 1, zone.get(RRCode.NS, "example.com").size());
        Assert.assertEquals("NSEC", 1, zone.get(RRCode.NSEC, "example.com").size());
        Assert.assertEquals("DNSKEYs", 2, zone.get(RRCode.DNSKEY, "example.com").size());
        Assert.assertEquals("the record after them", 1, zone.get(RRCode.A, "mail.example.com").size());

        // P-256 keys and signatures are each 64 bytes: all of the base64 was read.
        for (RR key : zone.get(RRCode.DNSKEY, "example.com")) {
            Assert.assertEquals(64, Base64.getDecoder().decode(((DNSKEYRR) key).getPublicKey()).length);
        }
        List<RR> signatures = zone.get(RRCode.RRSIG, "example.com");
        Assert.assertEquals(1, signatures.size());
        Assert.assertEquals(64, Base64.getDecoder().decode(((RRSIG) signatures.get(0)).getSignature()).length);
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
    public void theRecordAfterAnNsecKeepsItsTtl() throws Exception {
        // The NSEC's list of types ends where the next record starts.
        BindZone zone = parse(String.join("\n",
                "example.com. 3600 IN SOA ns1.example.com. hostmaster.example.com. 1 7200 3600 1209600 300",
                "example.com. 300 IN NSEC mail.example.com. NS SOA NSEC",
                "                  1234 IN NS ns1.example.com."));

        Assert.assertEquals(1234, zone.get(RRCode.NS, "example.com").get(0).getTtl());
    }

    @Test
    public void base64WithTwoSlashesIsNotAComment() throws Exception {
        // Zone files' comments start with ";" only.  "//" is common in base64.
        String key = "AAAA//AA" + "A".repeat(78) + "==";
        BindZone zone = parse(String.join("\n",
                "example.com. 3600 IN SOA ns1.example.com. hostmaster.example.com. 1 7200 3600 1209600 300",
                "example.com. 3600 IN DNSKEY 256 3 13 " + key));

        Assert.assertEquals(key, ((DNSKEYRR) zone.get(RRCode.DNSKEY, "example.com").get(0)).getPublicKey());
    }

    @Test
    public void base64MayBeBrokenAnywhere() throws Exception {
        // Only the joined words must be whole base64; each piece needn't be.
        String key = "rEwpGdSTu30g8T0RedPA+LG6dgs3pyTFWtVQVzAhAWxfAq4oMkRqt7dWNXFXIP2Vh3YzbY1dbhBS/5tyhNeEFg==";
        BindZone zone = parse(String.join("\n",
                "example.com. 3600 IN SOA ns1.example.com. hostmaster.example.com. 1 7200 3600 1209600 300",
                "example.com. 3600 IN DNSKEY 256 3 13 ( " + key.substring(0, 10) + " " + key.substring(10)
                        + " )"));

        Assert.assertEquals(key, ((DNSKEYRR) zone.get(RRCode.DNSKEY, "example.com").get(0)).getPublicKey());
    }

    private static final String DIGEST =
            "308B95B6C62CC68873C1AB5E0851552C5EA376CF45995DF60919F5D6EAE19F48";

    private static DSRR theDs(final BindZone zone) {
        List<RR> records = zone.get(RRCode.DS, "shop.example.com");
        Assert.assertEquals(1, records.size());
        return (DSRR) records.get(0);
    }

    @Test
    public void aDsWithItsDigestInTwoWordsIsRead() throws Exception {
        // As dnssec-signzone writes it, even one record per line.
        BindZone zone = parse(String.join("\n",
                "example.com. 3600 IN SOA ns1.example.com. hostmaster.example.com. 1 7200 3600 1209600 300",
                "shop.example.com. 3600 IN DS 22684 13 2 " + DIGEST.substring(0, 56) + " "
                        + DIGEST.substring(56),
                "www.example.com. 3600 IN A 192.0.2.1"));

        Assert.assertEquals(DIGEST, theDs(zone).getDigest());
        Assert.assertEquals("the record after it", 1, zone.get(RRCode.A, "www.example.com").size());
    }

    @Test
    public void aDsInParenthesesIsRead() throws Exception {
        BindZone zone = parse(String.join("\n",
                "example.com. 3600 IN SOA ns1.example.com. hostmaster.example.com. 1 7200 3600 1209600 300",
                "shop.example.com. 3600 IN DS 22684 13 2 (",
                "        " + DIGEST.substring(0, 32),
                "        " + DIGEST.substring(32) + " )"));

        Assert.assertEquals(DIGEST, theDs(zone).getDigest());
    }

    @Test
    public void aDsGoesOnTheWireAsRfc4034Says() throws Exception {
        // Key tag (2 bytes), algorithm, digest type, then the digest (section 5.1).
        DSRR ds = new DSRR("shop.example.com", 3600, 22684, 13, 2, "0aFF");

        Assert.assertArrayEquals(new byte[] {0x58, (byte) 0x9c, 13, 2, 0x0a, (byte) 0xff},
                ds.getBytes());
    }

    @Test
    public void aDsDigestMustBeHex() throws Exception {
        // A bad record stops the zone file there, with an error in the log.
        BindZone zone = parse(String.join("\n",
                "example.com. 3600 IN SOA ns1.example.com. hostmaster.example.com. 1 7200 3600 1209600 300",
                "shop.example.com. 3600 IN DS 22684 13 2 not+hex"));

        Assert.assertTrue(zone.get(RRCode.DS, "shop.example.com").isEmpty());
    }

    @Test
    public void base64PiecesThatLookLikeOtherWordsAreStillBase64() throws Exception {
        // In parentheses, a piece may happen to be all digits, all hex, or a
        // word such as NS; it is still part of the key.
        String key = "rEwpGdSTu30g8T0RedPA+LG6dgs3pyTFWtVQVzAhAWxfAq4oMkRqt7dWNXFXIP2Vh3YzbY1dbhBS/5tyhNeEFg==";
        String[] pieces = {"rEwp", "1234", "BEEF", "NS", key.substring(4 + 4 + 4 + 2)};
        String withPieces = "rEwp" + "1234" + "BEEF" + "NS" + key.substring(14);
        BindZone zone = parse(String.join("\n",
                "example.com. 3600 IN SOA ns1.example.com. hostmaster.example.com. 1 7200 3600 1209600 300",
                "example.com. 3600 IN DNSKEY 256 3 13 ( " + String.join(" ", pieces) + " )"));

        Assert.assertEquals(withPieces,
                ((DNSKEYRR) zone.get(RRCode.DNSKEY, "example.com").get(0)).getPublicKey());
    }

    @Test
    public void base64WithoutParenthesesEndsWithItsLine() throws Exception {
        // "www" is also good base64, but it starts the next record.
        String key = "rEwpGdSTu30g8T0RedPA+LG6dgs3pyTFWtVQVzAhAWxfAq4oMkRqt7dWNXFXIP2Vh3YzbY1dbhBS/5tyhNeEFg==";
        BindZone zone = parse(String.join("\n",
                "$ORIGIN example.com.",
                "@ 3600 IN SOA ns1.example.com. hostmaster.example.com. 1 7200 3600 1209600 300",
                "@ 3600 IN DNSKEY 256 3 13 " + key + " ; the zone-signing key",
                "www A 192.0.2.1"));

        Assert.assertEquals(key, ((DNSKEYRR) zone.get(RRCode.DNSKEY, "example.com").get(0)).getPublicKey());
        Assert.assertEquals(1, zone.get(RRCode.A, "www.example.com").size());
    }
}
