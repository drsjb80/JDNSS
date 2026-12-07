package edu.msudenver.cs.jdnss;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;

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
    private static final int NOERROR = BindAnswers.NOERROR;
    private static final int NXDOMAIN = BindAnswers.NXDOMAIN;

    private static BindAnswers bind;

    private ServedZones served;

    @BeforeClass
    public static void readBindAnswers() throws Exception {
        bind = new BindAnswers(new File(RESOURCES, "bind-answers.txt"));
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

    private static void check(final String question, final int rcode) throws Exception {
        bind.check(question, rcode);
    }
}
