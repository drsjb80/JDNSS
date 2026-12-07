package edu.msudenver.cs.jdnss;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Answers from a zone signed by BIND's dnssec-signzone, asked for with the
 * DO bit, compared with what BIND itself sends for the same zone.  Both are
 * in src/test/resources/dnssec: the zone in example.com, BIND's replies in
 * bind-answers.txt.  The signatures are good from 2026 to 2036.
 *
 * A validating resolver checks each RRset against its signatures, and a
 * "no" against NSEC records that prove it (RFC 4035 section 3.1).  So each
 * RRset must come with every one of its signatures, and each negative answer
 * or referral with the right NSEC records.
 */
public class DnssecAnswersTest {
    private static final File RESOURCES = new File("src/test/resources/dnssec");
    private static final int NOERROR = 0;
    private static final int NXDOMAIN = 3;

    /** BIND's reply to each question: section name to its lines. */
    private static Map<String, Map<String, List<String>>> bindAnswers;

    private ServedZones served;

    @BeforeClass
    public static void readBindAnswers() throws Exception {
        bindAnswers = new LinkedHashMap<>();
        Map<String, List<String>> sections = null;
        List<String> lines = null;

        for (String line : Files.readAllLines(new File(RESOURCES, "bind-answers.txt").toPath(),
                StandardCharsets.UTF_8)) {
            if (line.startsWith("#") || line.isBlank()) {
                continue;
            } else if (line.startsWith("== ")) {
                sections = new LinkedHashMap<>();
                bindAnswers.put(line.substring(3), sections);
            } else if (line.startsWith("-- ")) {
                lines = new ArrayList<>();
                sections.put(line.substring(3), lines);
            } else {
                lines.add(line);
            }
        }
    }

    @Before
    public void serveTheSignedZone() throws Exception {
        served = new ServedZones();
        served.addFiles(new File(RESOURCES, "example.com"));
    }

    @After
    public void restore() throws Exception {
        served.restore();
    }

    @Test
    public void bothSignaturesOverTheKeysAreSent() throws Exception {
        // The key-signing key and the zone-signing key each sign the DNSKEYs.
        check("example.com DNSKEY", NOERROR);
    }

    @Test
    public void anAnswerComesWithItsSignature() throws Exception {
        check("www.example.com A", NOERROR);
    }

    @Test
    public void noDataIsProvedByTheNamesOwnNsec() throws Exception {
        // www's NSEC lists its types, and MX isn't one of them.
        check("www.example.com MX", NOERROR);
    }

    @Test
    public void noSuchNameIsProvedByTwoNsecs() throws Exception {
        // One NSEC covers nothere (mail < nothere < ns1); another shows
        // there is no wildcard, *.example.com, to answer for it instead.
        check("nothere.example.com A", NXDOMAIN);
    }

    @Test
    public void aNameAfterTheLastIsCoveredByTheNsecThatWrapsAround() throws Exception {
        // The last NSEC, www's, points back to the zone's name.
        check("zzz.example.com A", NXDOMAIN);
    }

    @Test
    public void anEmptyNonTerminalIsProvedByTheNsecThatCoversIt() throws Exception {
        // _tcp has no records, so no NSEC, but _sip._tcp below it does.
        check("_tcp.example.com A", NOERROR);
    }

    @Test
    public void aReferralToASignedZoneCarriesItsDs() throws Exception {
        check("shop.example.com A", NOERROR);
    }

    @Test
    public void aReferralToAnUnsignedZoneProvesItHasNoDs() throws Exception {
        check("x.lab.example.com A", NOERROR);
    }

    @Test
    public void theParentZoneAnswersForADs() throws Exception {
        check("shop.example.com DS", NOERROR);
    }

    @Test
    public void theParentZoneProvesThereIsNoDs() throws Exception {
        check("lab.example.com DS", NOERROR);
    }

    // ---- asking, and comparing with BIND ----

    private static void check(final String question, final int rcode) throws Exception {
        Map<String, List<String>> expected = bindAnswers.get(question);
        Assert.assertNotNull("bind-answers.txt has no " + question, expected);

        String[] nameAndType = question.split(" ");
        DnsMessage reply = ServedZones.askWithDnssec(nameAndType[0], typeCode(nameAndType[1]));

        Assert.assertEquals(question + ": rcode", rcode, reply.rcode());
        for (Map.Entry<String, List<String>> section : expected.entrySet()) {
            Assert.assertEquals(question + ": " + section.getKey(),
                    sorted(section.getValue()),
                    sorted(DigFormat.records(records(reply, section.getKey()))));
        }
    }

    private static int typeCode(final String type) {
        return RRCode.valueOf(type).getCode();
    }

    private static List<DnsMessage.WireRecord> records(final DnsMessage reply,
                                                       final String section) {
        final int typeOpt = 41;
        switch (section) {
            case "answer":
                return reply.answers();
            case "authority":
                return reply.authorities();
            case "additional":
                // dig shows the OPT record apart, not with the additional records.
                List<DnsMessage.WireRecord> additionals = new ArrayList<>();
                for (DnsMessage.WireRecord record : reply.additionals()) {
                    if (typeOpt != record.type()) {
                        additionals.add(record);
                    }
                }
                return additionals;
            default:
                throw new IllegalArgumentException(section);
        }
    }

    /** Order within a section doesn't matter, nor how dig spaces things. */
    private static List<String> sorted(final List<String> lines) {
        List<String> words = new ArrayList<>();
        for (String line : lines) {
            words.add(DigFormat.words(line));
        }
        Collections.sort(words);
        return words;
    }
}
