package edu.msudenver.cs.jdnss;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;

/**
 * The zone of DnssecAnswersTest signed with NSEC3 opt-out (RFC 5155 section
 * 6), a salt and five extra iterations, compared with what BIND sends for
 * it.  Both are in src/test/resources/dnssec/nsec3-optout.
 *
 * With opt-out, an unsigned delegation (lab) has no NSEC3 of its own; the
 * NSEC3 whose hashes fall either side of its hash has the opt-out flag, to
 * say there may be unsigned delegations in between.  So the proof about lab
 * is the "closest provable encloser" instead: the nearest name above it
 * with an NSEC3, and the opt-out NSEC3 that covers lab.
 */
public class Nsec3OptOutAnswersTest {
    private static final File RESOURCES = new File("src/test/resources/dnssec/nsec3-optout");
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
    public void noDataIsProvedByTheNsec3MatchingTheName() throws Exception {
        check("www.example.com MX", NOERROR);
    }

    @Test
    public void noSuchNameWithASaltAndIterations() throws Exception {
        check("nothere.example.com A", NXDOMAIN);
    }

    @Test
    public void anotherNameThatIsNotThere() throws Exception {
        check("zzz.example.com A", NXDOMAIN);
    }

    @Test
    public void theClosestEncloserMayBeBelowTheZonesName() throws Exception {
        check("a.b.www.example.com A", NXDOMAIN);
    }

    @Test
    public void anEmptyNonTerminalHasAnNsec3OfItsOwn() throws Exception {
        check("_tcp.example.com A", NOERROR);
    }

    @Test
    public void aReferralToASignedZoneCarriesItsDs() throws Exception {
        // A signed delegation still has an NSEC3 of its own.
        check("shop.example.com A", NOERROR);
    }

    @Test
    public void aReferralToAnOptedOutZoneGivesTheClosestProvableEncloser() throws Exception {
        // Section 7.2.7.
        check("x.lab.example.com A", NOERROR);
    }

    @Test
    public void noDsAtAnOptedOutDelegationGivesTheClosestProvableEncloser() throws Exception {
        // Section 7.2.4.
        check("lab.example.com DS", NOERROR);
    }

    @Test
    public void aHashedNameIsNotThere() throws Exception {
        check("CS4PRC345L5G5FVTCQ70MD9G1HG2I88L.example.com NSEC3", NXDOMAIN);
    }

    private static void check(final String question, final int rcode) throws Exception {
        bind.check(question, rcode);
    }
}
