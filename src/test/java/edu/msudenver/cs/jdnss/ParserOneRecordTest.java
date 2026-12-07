package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Parser.forOneRecord: one record written as a line of a zone file, as a
 * zone database stores it.  The text comes from outside the zone files,
 * so no directive may run: $INCLUDE would read a file.
 */
public class ParserOneRecordTest {
    private static BindZone parse(final String line) throws Exception {
        BindZone zone = new BindZone("");
        Parser.forOneRecord(line, zone).RRs();
        return zone;
    }

    @Test
    public void readsARecord() throws Exception {
        Assert.assertEquals(List.of(new ARR("www.example.com", 3600, "192.0.2.1")),
                parse("www.example.com. 3600 IN A 192.0.2.1").get(RRCode.A, "www.example.com"));
    }

    @Test
    public void namesInTheDataNeedNoTrailingDot() throws Exception {
        // Relative to the root, mail.example.com is just that, as
        // PowerDNS writes names in its content column.
        Assert.assertEquals(List.of(new MXRR("example.com", 3600, "mail.example.com", 10)),
                parse("example.com. 3600 IN MX 10 mail.example.com").get(RRCode.MX, "example.com"));
    }

    @Test
    public void readsQuotedStrings() throws Exception {
        Assert.assertEquals(List.of(new TXTRR("example.com", 60, List.of("v=spf1 -all", "two words"))),
                parse("example.com. 60 IN TXT \"v=spf1 -all\" \"two words\"").get(RRCode.TXT, "example.com"));
    }

    @Test
    public void aRecordWithNoTtlIsMarkedSo() throws Exception {
        Assert.assertEquals(RR.NO_TTL,
                parse("www.example.com. IN A 192.0.2.1").get(RRCode.A, "www.example.com").get(0).ttl());
    }

    @Test
    public void includeIsRefused() throws Exception {
        Path included = Files.createTempFile("jdnss-include", ".zone");
        included.toFile().deleteOnExit();
        Files.writeString(included, "evil.example.com. 60 IN A 203.0.113.66\n", StandardCharsets.UTF_8);

        BindZone zone = parse("www.example.com. 60 IN A 192.0.2.1 $INCLUDE " + included);

        Assert.assertTrue("the file must not be read",
                zone.get(RRCode.A, "evil.example.com").isEmpty());
    }

    @Test
    public void aRefusedDirectiveFailsTheWholeLine() throws Exception {
        Parser parser = Parser.forOneRecord("www.example.com. 60 IN A 192.0.2.1 $INCLUDE x",
                new BindZone(""));
        parser.RRs();
        Assert.assertTrue(parser.failed());
    }

    @Test
    public void aLineThatIsReadWholeHasNotFailed() throws Exception {
        Parser parser = Parser.forOneRecord("www.example.com. 60 IN A 192.0.2.1", new BindZone(""));
        parser.RRs();
        Assert.assertFalse(parser.failed());
    }

    @Test
    public void originAndTtlAreRefused() throws Exception {
        BindZone zone = parse("$ORIGIN example.org. www 60 IN A 192.0.2.1");
        Assert.assertTrue(zone.get(RRCode.A, "www.example.org").isEmpty());

        zone = parse("$TTL 60 www.example.com. IN A 192.0.2.1");
        Assert.assertTrue(zone.get(RRCode.A, "www.example.com").isEmpty());
    }

    @Test
    public void aZoneFileWithTheRootAsOriginKeepsRelativeNamesAsTheyAre() throws Exception {
        // Not only for database rows: a relative name in the root zone was
        // given a stray trailing dot.
        BindZone zone = new BindZone("");
        new Parser(new java.io.ByteArrayInputStream(
                "www.example.com. 60 IN CNAME target.example.com\n".getBytes(StandardCharsets.UTF_8)),
                zone).RRs();
        Assert.assertEquals(List.of(new CNAMERR("www.example.com", 60, "target.example.com")),
                zone.get(RRCode.CNAME, "www.example.com"));
    }
}
