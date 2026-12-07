package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.FileInputStream;
import java.io.InputStream;
import java.util.List;

/**
 * --dnssecValidationEnabled checks each answer against its signatures before
 * it is sent.  These are real ones, made by BIND's dnssec-signzone for the
 * zone in src/test/resources/dnssec (ECDSA P-256, good from 2026 to 2036),
 * looked up the way the server looks them up: the records from the zone,
 * and their signatures from the zone too.
 */
public class RealSignaturesTest {
    private BindZone zone;

    private ServerSettings originalSettings;

    @After
    public void restoreSettings() {
        JDNSS.useSettings(originalSettings);
    }

    @Before
    public void readTheSignedZone() throws Exception {
        originalSettings = JDNSS.settings();
        zone = new BindZone("example.com");
        try (InputStream in = new FileInputStream("src/test/resources/dnssec/example.com")) {
            new Parser(in, zone, null).RRs();
        }
        TestSettings.use(args -> args.dnssecValidationEnabled = true);
    }

    private ValidationResult check(final RRCode type, final String name) {
        return ZoneValidator.validate(type, name, zone.get(type, name), zone);
    }

    @Test
    public void anAddressIsSignedRight() {
        Assert.assertEquals(ValidationResult.VALID, check(RRCode.A, "www.example.com"));
    }

    @Test
    public void theRecordsAtTheZonesNameAreSignedRight() {
        // Several records in a set are put in order before they are signed.
        for (RRCode type : List.of(RRCode.SOA, RRCode.NS, RRCode.MX, RRCode.DNSKEY, RRCode.NSEC)) {
            Assert.assertEquals(type.toString(), ValidationResult.VALID, check(type, "example.com"));
        }
    }

    @Test
    public void otherTypesAreSignedRight() {
        Assert.assertEquals(ValidationResult.VALID, check(RRCode.AAAA, "www.example.com"));
        Assert.assertEquals(ValidationResult.VALID, check(RRCode.SRV, "_sip._tcp.example.com"));
        Assert.assertEquals(ValidationResult.VALID, check(RRCode.DS, "shop.example.com"));
    }

    @Test
    public void nsec3RecordsAreSignedRight() throws Exception {
        // The same zone signed with NSEC3, a salt and opt-out.
        BindZone nsec3Zone = new BindZone("example.com");
        try (InputStream in = new FileInputStream("src/test/resources/dnssec/nsec3-optout/example.com")) {
            new Parser(in, nsec3Zone, null).RRs();
        }
        TestSettings.use(args -> args.dnssecValidationEnabled = true);

        Assert.assertEquals(ValidationResult.VALID, ZoneValidator.validate(RRCode.NSEC3PARAM,
                "example.com", nsec3Zone.get(RRCode.NSEC3PARAM, "example.com"), nsec3Zone));
        for (RR rr : nsec3Zone.getAll(RRCode.NSEC3)) {
            Assert.assertEquals(rr.name(), ValidationResult.VALID, ZoneValidator.validate(
                    RRCode.NSEC3, rr.name(), List.of(rr), nsec3Zone));
        }
    }

    @Test
    public void everyAlgorithmTheCheckKnowsWorks() throws Exception {
        // Zones in src/test/resources/dnssec/algorithms, each signed with one
        // key of an algorithm (RFC 8624's list): RSASHA1 (5), NSEC3RSASHA1 (7),
        // RSASHA256 (8), RSASHA512 (10) and ECDSAP384SHA384 (14).
        for (String algorithm : List.of("rsasha1", "nsec3rsasha1", "rsasha256", "rsasha512",
                "ecdsap384sha384")) {
            String name = algorithm + ".example";
            BindZone signed = new BindZone(name);
            try (InputStream in = new FileInputStream("src/test/resources/dnssec/algorithms/" + name)) {
                new Parser(in, signed, null).RRs();
            }
            TestSettings.use(args -> args.dnssecValidationEnabled = true);

            for (RRCode type : List.of(RRCode.SOA, RRCode.DNSKEY)) {
                Assert.assertEquals(name + " " + type, ValidationResult.VALID,
                        ZoneValidator.validate(type, name, signed.get(type, name), signed));
            }
            String www = "www." + name;
            Assert.assertEquals(www, ValidationResult.VALID,
                    ZoneValidator.validate(RRCode.A, www, signed.get(RRCode.A, www), signed));
        }
    }

    @Test
    public void aChangedRecordFailsItsSignature() {
        List<RR> changed = List.of(new ARR("www.example.com", 3600, "192.0.2.99"));

        Assert.assertEquals(ValidationResult.INVALID,
                ZoneValidator.validate(RRCode.A, "www.example.com", changed, zone));
    }

    @Test
    public void recordsWithNoSignatureAreUnsigned() {
        // Glue below a delegation belongs to the child zone, and isn't signed.
        Assert.assertEquals(ValidationResult.UNSIGNED, check(RRCode.A, "ns1.shop.example.com"));
    }
}
