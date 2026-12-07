package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.util.HexFormat;

/**
 * The hashed owner names of RFC 5155: SHA-1 over the name and the salt,
 * repeated.  The examples are from its Appendix A (salt aabbccdd, 12 more
 * iterations), and from zones BIND's dnssec-signzone signed.
 */
public class Nsec3HashTest {
    private static final byte[] APPENDIX_A_SALT = HexFormat.of().parseHex("aabbccdd");

    private static String hash(final String name, final byte[] salt, final int iterations) {
        return Nsec3Hash.hashedLabel(name, salt, iterations);
    }

    @Test
    public void hashesRfc5155sExamples() {
        String[][] examples = {
                {"example", "0P9MHAVEQVM6T7VBL5LOP2U3T2RP3TOM"},
                {"a.example", "35MTHGPGCU1QG68FAB165KLNSNK3DPVL"},
                {"ai.example", "GJEQE526PLBF1G8MKLP59ENFD789NJGI"},
                {"ns1.example", "2T7B4G4VSA5SMI47K61MV5BV1A22BOJR"},
                {"x.w.example", "B4UM86EGHHDS6NEA196SMVMLO4ORS995"},
                {"*.w.example", "R53BQ7CC2UVMUBFU5OCMM6PERS9TK9EN"},
        };
        for (String[] example : examples) {
            Assert.assertEquals(example[0], example[1], hash(example[0], APPENDIX_A_SALT, 12));
        }
    }

    @Test
    public void namesAreHashedInLowerCase() {
        // RFC 5155 section 5: the name in canonical form (RFC 4034 section 6.2).
        Assert.assertEquals("0P9MHAVEQVM6T7VBL5LOP2U3T2RP3TOM", hash("EXAMPLE", APPENDIX_A_SALT, 12));
    }

    @Test
    public void aFinalDotMakesNoDifference() {
        Assert.assertEquals("0P9MHAVEQVM6T7VBL5LOP2U3T2RP3TOM", hash("example.", APPENDIX_A_SALT, 12));
    }

    @Test
    public void noSaltAndNoMoreIterations() {
        // As BIND signs by default, and RFC 9276 recommends.
        Assert.assertEquals("ONIB9MGUB9H0RML3CDF5BGRJ59DKJHVK", hash("example.com", new byte[0], 0));
    }

    @Test
    public void aSaltAndMoreIterations() {
        Assert.assertEquals("V86IM31MPVUTUHHO50TN6K3CEHNEPDOE",
                hash("example.com", APPENDIX_A_SALT, 5));
    }
}
