package edu.msudenver.cs.jdnss;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;

/**
 * The zone of DnssecAnswersTest signed with NSEC3 instead (RFC 5155), with
 * no salt and no extra iterations, compared with what BIND sends for it.
 * Both are in src/test/resources/dnssec/nsec3.
 *
 * NSEC3 records name hashes of the zone's names, in the order of the hashes.
 * A "no" is proved by the NSEC3 whose hash matches a name, or by one whose
 * hash and next hash fall either side of the hash of a name that isn't
 * there ("covers" it).
 */
public class Nsec3AnswersTest {
    private static final File RESOURCES = new File("src/test/resources/dnssec/nsec3");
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
    public void theHashParametersAreAnswered() throws Exception {
        check("example.com NSEC3PARAM", NOERROR);
    }

    @Test
    public void anAnswerComesWithItsSignature() throws Exception {
        check("www.example.com A", NOERROR);
    }

    @Test
    public void noDataIsProvedByTheNsec3MatchingTheName() throws Exception {
        // Section 7.2.3: www's NSEC3 lists its types, and MX isn't one.
        check("www.example.com MX", NOERROR);
    }

    @Test
    public void anNsec3IsNotAnAnswerAtAnOrdinaryName() throws Exception {
        // NSEC3 records belong to the hashed names, never the names themselves.
        check("www.example.com NSEC3", NOERROR);
    }

    @Test
    public void noSuchNameIsProvedByTheClosestEncloserProof() throws Exception {
        // Section 7.2.2: example.com's NSEC3 shows it exists; another covers
        // nothere.example.com; another covers *.example.com.  Here one NSEC3
        // does both of the last two.
        check("nothere.example.com A", NXDOMAIN);
    }

    @Test
    public void anotherNameThatIsNotThere() throws Exception {
        check("zzz.example.com A", NXDOMAIN);
    }

    @Test
    public void theClosestEncloserMayBeBelowTheZonesName() throws Exception {
        // www exists, so it is the closest encloser; b.www is the next closer.
        check("a.b.www.example.com A", NXDOMAIN);
    }

    @Test
    public void anEmptyNonTerminalHasAnNsec3OfItsOwn() throws Exception {
        // Unlike NSEC: _tcp's NSEC3 lists no types at all.
        check("_tcp.example.com A", NOERROR);
    }

    @Test
    public void aReferralToASignedZoneCarriesItsDs() throws Exception {
        check("shop.example.com A", NOERROR);
    }

    @Test
    public void aReferralToAnUnsignedZoneProvesItHasNoDs() throws Exception {
        // Section 7.2.7: lab's NSEC3 lists NS but not DS.
        check("x.lab.example.com A", NOERROR);
    }

    @Test
    public void theParentZoneAnswersForADs() throws Exception {
        check("shop.example.com DS", NOERROR);
    }

    @Test
    public void theParentZoneProvesThereIsNoDs() throws Exception {
        // Section 7.2.4.
        check("lab.example.com DS", NOERROR);
    }

    @Test
    public void aHashedNameIsNotThere() throws Exception {
        // Section 7.2.8: even asked for its NSEC3, a hashed owner name is
        // treated as a name that doesn't exist.
        check("4CC9SEL0PILBFT7DTCS8A5AT8HOSG92K.example.com NSEC3", NXDOMAIN);
    }

    private static void check(final String question, final int rcode) throws Exception {
        bind.check(question, rcode);
    }
}
