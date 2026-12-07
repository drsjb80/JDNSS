package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class CanonicalOrderTest {
    @Test
    public void namesSortAsInRfc4034() {
        // The example in RFC 4034 section 6.1, without its escaped labels.
        List<String> inOrder = Arrays.asList(
                "example", "a.example", "yljkjljk.a.example", "Z.a.example",
                "zABC.a.EXAMPLE", "z.example", "*.z.example");

        List<String> shuffled = new ArrayList<>(inOrder);
        Collections.reverse(shuffled);
        shuffled.sort(CanonicalOrder::compare);

        Assert.assertEquals(inOrder, shuffled);
    }

    @Test
    public void caseDoesNotMatter() {
        Assert.assertEquals(0, CanonicalOrder.compare("WWW.Example.COM", "www.example.com"));
    }

    @Test
    public void anUnderscoreSortsBeforeALetter() {
        // As bytes: "_" is 0x5F, "l" is 0x6C.
        Assert.assertTrue(CanonicalOrder.compare("_sip._tcp.example.com", "lab.example.com") < 0);
    }

    @Test
    public void aWildcardSortsRightAfterItsParent() {
        // "*" is 0x2A, before any letter, digit, hyphen or underscore.
        Assert.assertTrue(CanonicalOrder.compare("example.com", "*.example.com") < 0);
        Assert.assertTrue(CanonicalOrder.compare("*.example.com", "_sip._tcp.example.com") < 0);
    }

    @Test
    public void aNsecCoversTheNamesBetweenItsOwnerAndTheNext() {
        Assert.assertTrue(CanonicalOrder.covers("mail.example.com", "ns1.example.com",
                "nothere.example.com", "example.com"));
        Assert.assertFalse("not its own name", CanonicalOrder.covers("mail.example.com",
                "ns1.example.com", "mail.example.com", "example.com"));
        Assert.assertFalse("not the next one", CanonicalOrder.covers("mail.example.com",
                "ns1.example.com", "ns1.example.com", "example.com"));
    }

    @Test
    public void theLastNsecCoversEverythingAfterIt() {
        // Its next name is the zone's own, which comes before every other.
        Assert.assertTrue(CanonicalOrder.covers("www.example.com", "example.com",
                "zzz.example.com", "example.com"));
        Assert.assertFalse(CanonicalOrder.covers("www.example.com", "example.com",
                "mail.example.com", "example.com"));
    }
}
