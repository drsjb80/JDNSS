package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

public class ParserTest {

    @Test
    public void parsesOriginTtlAndCoreRecords() throws Exception {
        String zoneText = String.join("\n",
                "$ORIGIN test.com.",
                "$TTL 300",
                "@ IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 3600 )",
                "@ IN NS ns1.test.com.",
                "www A 192.168.1.2",
                "mail MX 10 mail.test.com.",
                "txt TXT \"hello\"");

        BindZone zone = parseZone(zoneText, "test.com");

        List<RR> aRecords = zone.get(RRCode.A, "www.test.com");
        List<RR> nsRecords = zone.get(RRCode.NS, "test.com");
        List<RR> mxRecords = zone.get(RRCode.MX, "mail.test.com");
        List<RR> txtRecords = zone.get(RRCode.TXT, "txt.test.com");

        Assert.assertEquals(1, aRecords.size());
        Assert.assertEquals(1, nsRecords.size());
        Assert.assertEquals(1, mxRecords.size());
        Assert.assertEquals(1, txtRecords.size());

        Assert.assertEquals(300, aRecords.get(0).getTtl());
        Assert.assertEquals(300, mxRecords.get(0).getTtl());
    }

    @Test
    public void anExplicitTtlWinsOverTheSoasTtl() throws Exception {
        // RFC 1035 section 5.1: a TTL on the line is the record's TTL, even
        // one lower than the SOA's.  It was once raised to the SOA's TTL.
        String zoneText = String.join("\n",
                "$ORIGIN test.com.",
                "@ 3600 IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 3600 )",
                "www 100 IN A 192.168.1.2");

        BindZone zone = parseZone(zoneText, "test.com");
        List<RR> aRecords = zone.get(RRCode.A, "www.test.com");

        Assert.assertEquals(1, aRecords.size());
        Assert.assertEquals(100, aRecords.get(0).getTtl());
    }

    @Test
    public void anExplicitTtlWinsOverTheZoneTtl() throws Exception {
        String zoneText = String.join("\n",
                "$ORIGIN test.com.",
                "$TTL 3600",
                "@ IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 3600 )",
                "changing 60 IN A 192.168.1.2",
                "after IN A 192.168.1.3");

        BindZone zone = parseZone(zoneText, "test.com");

        Assert.assertEquals(60, zone.get(RRCode.A, "changing.test.com").get(0).getTtl());
        Assert.assertEquals("the next line is back to $TTL",
                3600, zone.get(RRCode.A, "after.test.com").get(0).getTtl());
    }

    @Test
    public void soaWithNoTtlAnywhereUsesItsMinimumField() throws Exception {
        // No $TTL and no TTL on the SOA line.  The SOA is read before its own
        // minimum field, so it once got -1, sent as 4294967295 seconds.
        String zoneText = String.join("\n",
                "$ORIGIN test.com.",
                "@ IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 86400 )",
                "www A 192.168.1.2");

        BindZone zone = parseZone(zoneText, "test.com");

        Assert.assertEquals(86400, zone.get(RRCode.SOA, "test.com").get(0).getTtl());
        Assert.assertEquals(86400, zone.get(RRCode.A, "www.test.com").get(0).getTtl());
    }

    @Test
    public void soaWithNoTtlOfItsOwnUsesTheZoneTtl() throws Exception {
        String zoneText = String.join("\n",
                "$ORIGIN test.com.",
                "$TTL 300",
                "@ IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 86400 )");

        BindZone zone = parseZone(zoneText, "test.com");

        Assert.assertEquals(300, zone.get(RRCode.SOA, "test.com").get(0).getTtl());
    }

    @Test
    public void includeLoadsRecordsFromExternalFile() throws Exception {
        Path includeFile = Files.createTempFile("jdnss-include", ".zone");
        Files.writeString(includeFile, "api A 192.168.1.99\n", StandardCharsets.UTF_8);

        try {
            String zoneText = String.join("\n",
                    "$ORIGIN test.com.",
                    "@ IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 3600 )",
                    "$INCLUDE " + includeFile.toAbsolutePath());

            BindZone zone = parseZone(zoneText, "test.com");
            List<RR> aRecords = zone.get(RRCode.A, "api.test.com");

            Assert.assertEquals(1, aRecords.size());
            Assert.assertEquals(3600, aRecords.get(0).getTtl());
        } finally {
            Files.deleteIfExists(includeFile);
        }
    }

    @Test
    public void includeLoadsRelativePathFromZoneFileDirectory() throws Exception {
        Path zoneDirectory = Files.createTempDirectory("jdnss-zone-dir");
        Path includeFile = zoneDirectory.resolve("relative-include.zone");
        Files.writeString(includeFile, "api A 192.168.1.99\n", StandardCharsets.UTF_8);

        try {
            String zoneText = String.join("\n",
                    "$ORIGIN test.com.",
                    "@ IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 3600 )",
                    "$INCLUDE relative-include.zone");

            BindZone zone = parseZone(zoneText, "test.com", zoneDirectory);
            List<RR> aRecords = zone.get(RRCode.A, "api.test.com");

            Assert.assertEquals(1, aRecords.size());
            Assert.assertEquals(3600, aRecords.get(0).getTtl());
        } finally {
            Files.deleteIfExists(includeFile);
            Files.deleteIfExists(zoneDirectory);
        }
    }

    @Test
    public void includeMissingFileDoesNotAbortParsing() throws Exception {
        String zoneText = String.join("\n",
                "$ORIGIN test.com.",
                "$INCLUDE /tmp/definitely-does-not-exist-jdnss.zone",
                "@ IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 3600 )",
                "www A 192.168.1.2");

        BindZone zone = parseZone(zoneText, "test.com");
        List<RR> aRecords = zone.get(RRCode.A, "www.test.com");

        Assert.assertEquals(1, aRecords.size());
    }

    @Test
    public void parsesArpaPointerShorthandName() throws Exception {
        String zoneText = String.join("\n",
                "$ORIGIN 1.168.192.in-addr.arpa.",
                "@ IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 3600 )",
                "2 IN PTR host.test.com.");

        BindZone zone = parseZone(zoneText, "1.168.192.in-addr.arpa");
        List<RR> ptrRecords = zone.get(RRCode.PTR, "2.1.168.192.in-addr.arpa");

        Assert.assertEquals(1, ptrRecords.size());
        Assert.assertEquals("host.test.com", ptrRecords.get(0).getString());
    }

    @Test
    public void parsesHinfoAndAaaaRecords() throws Exception {
        String zoneText = String.join("\n",
                "$ORIGIN test.com.",
                "@ IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 3600 )",
                "host AAAA 2001:db8::1",
                "host HINFO \"x86_64\" \"linux\"");

        BindZone zone = parseZone(zoneText, "test.com");
        List<RR> aaaaRecords = zone.get(RRCode.AAAA, "host.test.com");
        List<RR> hinfoRecords = zone.get(RRCode.HINFO, "host.test.com");

        Assert.assertEquals(1, aaaaRecords.size());
        Assert.assertEquals(1, hinfoRecords.size());
        Assert.assertTrue(aaaaRecords.get(0) instanceof AAAARR);
        Assert.assertTrue(hinfoRecords.get(0) instanceof HINFORR);
    }

    @Test
    public void ipv6AddressesWithZeroGroupsKeepTheirValue() throws Exception {
        // Zero groups were once squeezed out of the text, so 2001:db8:0:1::5
        // became 2001:db8::1::5, which isn't an address at all.
        String[] addresses = {"2001:db8:0:1::5", "2001:db8:1:0:0:0:0:5", "2001:0db8::01:5",
            "0:0:0:0:0:0:13.1.68.3", "::ffff:129.144.52.38", "fe80::"};
        for (String address : addresses) {
            String zoneText = String.join("\n",
                    "$ORIGIN test.com.",
                    "@ IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 3600 )",
                    "host AAAA " + address);

            BindZone zone = parseZone(zoneText, "test.com");
            byte[] rdata = zone.get(RRCode.AAAA, "host.test.com").get(0).getBytes();

            Assert.assertArrayEquals(address, sixteenBytes(address), rdata);
        }
    }

    /** The address as Java reads it, always as 16 bytes. */
    private static byte[] sixteenBytes(final String address) throws Exception {
        byte[] bytes = java.net.InetAddress.getByName(address).getAddress();
        if (16 == bytes.length) {
            return bytes;
        }
        // Java turns ::ffff:a.b.c.d into an IPv4 address: put the mapping back.
        byte[] ipv6 = new byte[16];
        ipv6[10] = (byte) 0xff;
        ipv6[11] = (byte) 0xff;
        System.arraycopy(bytes, 0, ipv6, 12, 4);
        return ipv6;
    }

    @Test
    public void aTargetOfADotIsTheRoot() throws Exception {
        // A null MX (RFC 7505) and an SRV for a service not offered
        // (RFC 2782) both point at ".", the root: a name of no labels.
        String zoneText = String.join("\n",
                "$ORIGIN example.com.",
                "@ IN SOA ns1.example.com. hostmaster.example.com. ( 1 7200 3600 1209600 3600 )",
                "www MX 0 .",
                "_pop3._tcp SRV 0 0 0 .");

        BindZone zone = parseZone(zoneText, "example.com");

        Assert.assertArrayEquals(new byte[] {0, 0, 0},
                zone.get(RRCode.MX, "www.example.com").get(0).getBytes());
        Assert.assertArrayEquals(new byte[] {0, 0, 0, 0, 0, 0, 0},
                zone.get(RRCode.SRV, "_pop3._tcp.example.com").get(0).getBytes());
    }

    @Test
    public void aTxtRecordKeepsEveryString() throws Exception {
        String zoneText = String.join("\n",
                "$ORIGIN example.com.",
                "@ IN SOA ns1.example.com. hostmaster.example.com. ( 1 7200 3600 1209600 3600 )",
                "multi TXT \"ab\" \"c\"",
                "next A 192.0.2.1");

        BindZone zone = parseZone(zoneText, "example.com");

        Assert.assertArrayEquals(new byte[] {2, 'a', 'b', 1, 'c'},
                zone.get(RRCode.TXT, "multi.example.com").get(0).getBytes());
        Assert.assertEquals("the line after is still read",
                1, zone.get(RRCode.A, "next.example.com").size());
    }

    @Test
    public void txtStringsCanGoOverSeveralLinesInParentheses() throws Exception {
        String zoneText = String.join("\n",
                "$ORIGIN example.com.",
                "@ IN SOA ns1.example.com. hostmaster.example.com. ( 1 7200 3600 1209600 3600 )",
                "key TXT ( \"ab\"   ; the first piece",
                "          \"c\" )",
                "next A 192.0.2.1");

        BindZone zone = parseZone(zoneText, "example.com");

        Assert.assertArrayEquals(new byte[] {2, 'a', 'b', 1, 'c'},
                zone.get(RRCode.TXT, "key.example.com").get(0).getBytes());
        Assert.assertEquals(1, zone.get(RRCode.A, "next.example.com").size());
    }

    @Test
    public void theRecordAfterParenthesesHasItsOwnName() throws Exception {
        String zoneText = String.join("\n",
                "$ORIGIN example.com.",
                "@ IN SOA ns1.example.com. hostmaster.example.com. ( 1 7200 3600 1209600 3600 )",
                "key TXT ( \"ab\"",
                "          \"c\" )",
                "",
                "; a comment",
                "cafe IN TXT \"d\"");

        BindZone zone = parseZone(zoneText, "example.com");

        Assert.assertEquals(1, zone.get(RRCode.TXT, "key.example.com").size());
        Assert.assertEquals(1, zone.get(RRCode.TXT, "cafe.example.com").size());
    }

    @Test
    public void namesSpelledWithHexDigitsAreNames() throws Exception {
        // "a", "cafe" and "beef" are also hexadecimal numbers, which the
        // tokenizer reads as such: they were dropped as owners and targets.
        String zoneText = String.join("\n",
                "$ORIGIN example.com.",
                "@ IN SOA ns1.example.com. hostmaster.example.com. ( 1 7200 3600 1209600 3600 )",
                "a IN A 192.0.2.1",
                "cafe IN A 192.0.2.2",
                "www IN CNAME beef");

        BindZone zone = parseZone(zoneText, "example.com");

        Assert.assertEquals(1, zone.get(RRCode.A, "a.example.com").size());
        Assert.assertEquals(1, zone.get(RRCode.A, "cafe.example.com").size());
        Assert.assertEquals("beef.example.com",
                zone.get(RRCode.CNAME, "www.example.com").get(0).getString());
    }

    @Test
    public void aTxtRecordWithNoStringsIsLeftOut() throws Exception {
        String zoneText = String.join("\n",
                "$ORIGIN example.com.",
                "@ IN SOA ns1.example.com. hostmaster.example.com. ( 1 7200 3600 1209600 3600 )",
                "empty TXT ( )");

        BindZone zone = parseZone(zoneText, "example.com");

        Assert.assertTrue(zone.get(RRCode.TXT, "empty.example.com").isEmpty());
    }

    @Test
    public void caaRecordsAreReadAsTheyAreWritten() throws Exception {
        // RFC 8659 section 4.1: the tag is a bare word, the value quoted.
        String zoneText = String.join("\n",
                "$ORIGIN example.com.",
                "@ IN SOA ns1.example.com. hostmaster.example.com. ( 1 7200 3600 1209600 3600 )",
                "@ CAA 0 issue \"letsencrypt.org\"",
                "@ CAA 128 iodef \"mailto:security@example.com\"",
                "@ CAA 0 issuewild ca.example.net");

        BindZone zone = parseZone(zoneText, "example.com");
        List<RR> caa = zone.get(RRCode.CAA, "example.com");

        Assert.assertEquals(3, caa.size());
        byte[] first = caa.get(0).getBytes();
        Assert.assertEquals(0, first[0]);
        Assert.assertEquals(5, first[1]);
        Assert.assertEquals("issueletsencrypt.org",
                new String(first, 2, first.length - 2, StandardCharsets.US_ASCII));
    }

    @Test
    public void originDirectiveChangesSubsequentRelativeNames() throws Exception {
        String zoneText = String.join("\n",
                "$ORIGIN test.com.",
                "@ IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 3600 )",
                "www A 192.168.1.2",
                "$ORIGIN alt.test.com.",
                "api A 192.168.1.3");

        BindZone zone = parseZone(zoneText, "test.com");

        Assert.assertEquals(1, zone.get(RRCode.A, "www.test.com").size());
        Assert.assertEquals(1, zone.get(RRCode.A, "api.alt.test.com").size());
    }

    @Test
    public void ttlSuffixHoursAreConvertedToSeconds() throws Exception {
        String zoneText = String.join("\n",
                "$ORIGIN test.com.",
                "@ 1H IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 3600 )",
                "www 2H IN A 192.168.1.2");

        BindZone zone = parseZone(zoneText, "test.com");
        List<RR> aRecords = zone.get(RRCode.A, "www.test.com");

        Assert.assertEquals(1, aRecords.size());
        Assert.assertEquals(7200, aRecords.get(0).getTtl());
    }

    @Test
    public void ttlSuffixWeeksAreConvertedToSeconds() throws Exception {
        String zoneText = String.join("\n",
                "$ORIGIN test.com.",
                "@ 1W IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 3600 )",
                "www A 192.168.1.2");

        BindZone zone = parseZone(zoneText, "test.com");
        List<RR> aRecords = zone.get(RRCode.A, "www.test.com");

        Assert.assertEquals(1, aRecords.size());
        Assert.assertEquals(604800, aRecords.get(0).getTtl());
    }

    @Test
    public void includeWithOriginDirectiveAffectsFollowingRecords() throws Exception {
        Path includeFile = Files.createTempFile("jdnss-include-origin", ".zone");
        Files.writeString(includeFile, String.join("\n",
                "$ORIGIN child.test.com.",
                "api A 192.168.1.99"), StandardCharsets.UTF_8);

        try {
            String zoneText = String.join("\n",
                    "$ORIGIN test.com.",
                    "@ IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 3600 )",
                    "$INCLUDE " + includeFile.toAbsolutePath(),
                    "www A 192.168.1.2");

            BindZone zone = parseZone(zoneText, "test.com");

            Assert.assertEquals(1, zone.get(RRCode.A, "api.child.test.com").size());
            Assert.assertEquals(1, zone.get(RRCode.A, "www.child.test.com").size());
        } finally {
            Files.deleteIfExists(includeFile);
        }
    }

    @Test
    public void nestedIncludeLoadsInnerFileRecords() throws Exception {
        Path innerInclude = Files.createTempFile("jdnss-include-inner", ".zone");
        Path outerInclude = Files.createTempFile("jdnss-include-outer", ".zone");

        Files.writeString(innerInclude, "nested A 192.168.1.77\n", StandardCharsets.UTF_8);
        Files.writeString(outerInclude,
                "$INCLUDE " + innerInclude.toAbsolutePath() + "\n",
                StandardCharsets.UTF_8);

        try {
            String zoneText = String.join("\n",
                    "$ORIGIN test.com.",
                    "@ IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 3600 )",
                    "$INCLUDE " + outerInclude.toAbsolutePath());

            BindZone zone = parseZone(zoneText, "test.com");

            Assert.assertEquals(1, zone.get(RRCode.A, "nested.test.com").size());
        } finally {
            Files.deleteIfExists(innerInclude);
            Files.deleteIfExists(outerInclude);
        }
    }

    @Test
    public void malformedLineDoesNotAbortFollowingRecords() throws Exception {
        String zoneText = String.join("\n",
                "$ORIGIN test.com.",
                "@ IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 3600 )",
                "broken ?",
                "www A 192.168.1.2");

        BindZone zone = parseZone(zoneText, "test.com");

        Assert.assertEquals(1, zone.get(RRCode.A, "www.test.com").size());
        Assert.assertEquals(0, zone.get(RRCode.A, "broken.test.com").size());
    }

    @Test
    public void nestedIncludeWithMissingInnerFileDoesNotAbortOuterParsing() throws Exception {
        Path outerInclude = Files.createTempFile("jdnss-include-outer-missing", ".zone");
        Path missingInner = outerInclude.resolveSibling("definitely-missing-jdnss-inner.zone");

        Files.writeString(outerInclude,
                String.join("\n",
                        "$INCLUDE " + missingInner,
                        "nested A 192.168.1.77",
                        "api A 192.168.1.88"),
                StandardCharsets.UTF_8);

        try {
            String zoneText = String.join("\n",
                    "$ORIGIN test.com.",
                    "@ IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 3600 )",
                    "$INCLUDE " + outerInclude.toAbsolutePath(),
                    "www A 192.168.1.2");

            BindZone zone = parseZone(zoneText, "test.com");

            Assert.assertEquals(1, zone.get(RRCode.A, "nested.test.com").size());
            Assert.assertEquals(1, zone.get(RRCode.A, "api.test.com").size());
            Assert.assertEquals(1, zone.get(RRCode.A, "www.test.com").size());
        } finally {
            Files.deleteIfExists(outerInclude);
        }
    }

    @Test
    public void includeCycleIsDetectedWithoutInfiniteRecursion() throws Exception {
        Path recursiveInclude = Files.createTempFile("jdnss-include-cycle", ".zone");

        Files.writeString(recursiveInclude,
                String.join("\n",
                        "$INCLUDE " + recursiveInclude.toAbsolutePath(),
                        "loop A 192.168.1.77"),
                StandardCharsets.UTF_8);

        try {
            String zoneText = String.join("\n",
                    "$ORIGIN test.com.",
                    "@ IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 3600 )",
                    "$INCLUDE " + recursiveInclude.toAbsolutePath(),
                    "www A 192.168.1.2");

            BindZone zone = parseZone(zoneText, "test.com");

            Assert.assertEquals(1, zone.get(RRCode.A, "loop.test.com").size());
            Assert.assertEquals(1, zone.get(RRCode.A, "www.test.com").size());
        } finally {
            Files.deleteIfExists(recursiveInclude);
        }
    }

    @Test
    public void includeDepthLimitSkipsTooDeepIncludes() throws Exception {
        Path includeDirectory = Files.createTempDirectory("jdnss-include-depth");
        int maxIndex = Parser.MAX_INCLUDE_DEPTH + 1;

        try {
            Path[] includeFiles = new Path[maxIndex + 1];
            for (int i = 0; i <= maxIndex; i++) {
                includeFiles[i] = includeDirectory.resolve("depth-" + i + ".zone");
            }

            for (int i = maxIndex; i >= 0; i--) {
                StringBuilder content = new StringBuilder();
                if (i < maxIndex) {
                    content.append("$INCLUDE ")
                            .append(includeFiles[i + 1].toAbsolutePath())
                            .append("\n");
                }
                content.append("node").append(i).append(" A 192.168.1.")
                        .append((i % 200) + 1)
                        .append("\n");

                Files.writeString(includeFiles[i], content.toString(), StandardCharsets.UTF_8);
            }

            String zoneText = String.join("\n",
                    "$ORIGIN test.com.",
                    "@ IN SOA ns1.test.com. hostmaster.test.com. ( 1 7200 3600 1209600 3600 )",
                    "$INCLUDE " + includeFiles[0].toAbsolutePath(),
                    "www A 192.168.1.2");

            BindZone zone = parseZone(zoneText, "test.com");

            Assert.assertEquals(1, zone.get(RRCode.A, "node0.test.com").size());
            Assert.assertEquals(1, zone.get(RRCode.A,
                    "node" + (Parser.MAX_INCLUDE_DEPTH - 1) + ".test.com").size());
            Assert.assertEquals(0, zone.get(RRCode.A,
                    "node" + Parser.MAX_INCLUDE_DEPTH + ".test.com").size());
            Assert.assertEquals(1, zone.get(RRCode.A, "www.test.com").size());
        } finally {
            Files.walk(includeDirectory)
                    .sorted(Comparator.reverseOrder())
                    .forEach(path -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (Exception ignored) {
                        }
                    });
        }
    }

    private static BindZone parseZone(final String zoneText, final String zoneName) throws Exception {
        return parseZone(zoneText, zoneName, null);
    }

    private static BindZone parseZone(final String zoneText, final String zoneName,
                                      final Path includeDirectory) throws Exception {
        BindZone zone = new BindZone(zoneName);
        ByteArrayInputStream input = new ByteArrayInputStream(zoneText.getBytes(StandardCharsets.UTF_8));
        Parser parser = new Parser(input, zone,
                includeDirectory == null ? null : includeDirectory.toFile());
        parser.RRs();
        return zone;
    }
}
