package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.nio.charset.StandardCharsets;

/** RFC 4648 section 10's examples, without the "=" padding NSEC3 leaves off. */
public class Base32HexTest {
    private static final String[][] EXAMPLES = {
            {"", ""},
            {"f", "CO"},
            {"fo", "CPNG"},
            {"foo", "CPNMU"},
            {"foob", "CPNMUOG"},
            {"fooba", "CPNMUOJ1"},
            {"foobar", "CPNMUOJ1E8"},
    };

    @Test
    public void encodesRfc4648sExamples() {
        for (String[] example : EXAMPLES) {
            Assert.assertEquals(example[0], example[1],
                    Base32Hex.encode(example[0].getBytes(StandardCharsets.US_ASCII)));
        }
    }

    @Test
    public void decodesRfc4648sExamples() {
        for (String[] example : EXAMPLES) {
            Assert.assertArrayEquals(example[1], example[0].getBytes(StandardCharsets.US_ASCII),
                    Base32Hex.decode(example[1]));
        }
    }

    @Test
    public void decodesLowerCase() {
        // Names are compared without regard to case, so hashes come both ways.
        Assert.assertArrayEquals("foobar".getBytes(StandardCharsets.US_ASCII),
                Base32Hex.decode("cpnmuoj1e8"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void refusesLettersPastV() {
        Base32Hex.decode("CPNW");
    }

    @Test
    public void knowsItsOwnAlphabet() {
        Assert.assertTrue(Base32Hex.isBase32Hex("0P9MHAVEQVM6T7VBL5LOP2U3T2RP3TOM"));
        Assert.assertTrue(Base32Hex.isBase32Hex("0p9mhaveqvm6t7vbl5lop2u3t2rp3tom"));
        Assert.assertFalse(Base32Hex.isBase32Hex("0P9MHAVEQVM6T7VBL5LOP2U3T2RP3TOW"));
        Assert.assertFalse(Base32Hex.isBase32Hex(""));
    }
}
