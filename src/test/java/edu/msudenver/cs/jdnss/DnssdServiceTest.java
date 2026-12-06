package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.util.List;

/** What a DNS-SD service may be called and carry (RFC 6763 sections 4.1, 6 and 7). */
public class DnssdServiceTest {
    private static DnssdService web(final String instance) {
        return new DnssdService(instance, "_http._tcp", 8080, List.of("path=/"));
    }

    @Test
    public void anInstanceNameMayHoldSpacesDotsAndAnyLanguage() {
        // Section 4.1.1: it is meant for people to read.
        web("Lab 3 Web Server v1.2");
        web("Imprimante à côté");
        web("会議室のプリンタ");
    }

    @Test
    public void anInstanceNameMayNotBeEmptyLongerThan63BytesOrHoldControlCharacters() {
        for (String bad : new String[] {"", "a".repeat(64), "tab\there", "bell\u0007",
            "del\u007f", "é".repeat(32)}) {
            Assert.assertThrows(bad, IllegalArgumentException.class, () -> web(bad));
        }
        web("a".repeat(63));
    }

    @Test
    public void aServiceTypeIsAnUnderscoredNameThenTcpOrUdp() {
        // Section 7: 1-15 letters, digits and hyphens, with at least one
        // letter, beginning and ending with a letter or digit, no "--".
        for (String good : new String[] {"_http._tcp", "_ipp._tcp", "_raop._udp",
            "_x._udp", "_a-b._tcp", "_HTTP._TCP", "_123456789abcdef._tcp"}) {
            new DnssdService("x", good, 1, List.of());
        }
        for (String bad : new String[] {"http._tcp", "_http", "_http._sctp", "_._tcp",
            "_-http._tcp", "_http-._tcp", "_ht--tp._tcp", "_80._tcp",
            "_1234567890abcdef._tcp", "_ht tp._tcp", "_http._tcp.local"}) {
            Assert.assertThrows(bad, IllegalArgumentException.class,
                    () -> new DnssdService("x", bad, 1, List.of()));
        }
    }

    @Test
    public void thePortMustBeARealPort() {
        Assert.assertThrows(IllegalArgumentException.class,
                () -> new DnssdService("x", "_http._tcp", 0, List.of()));
        Assert.assertThrows(IllegalArgumentException.class,
                () -> new DnssdService("x", "_http._tcp", 65_536, List.of()));
        new DnssdService("x", "_http._tcp", 65_535, List.of());
    }

    @Test
    public void textStringsAreKeyEqualsValueOrABareKey() {
        // Section 6.4: a key is printable ASCII without '='; no '=' at all
        // makes a boolean attribute.
        new DnssdService("x", "_http._tcp", 1, List.of("path=/a=b c", "secure", "k="));
        for (String bad : new String[] {"=value", "", "k\u0001=v", "ké=v"}) {
            Assert.assertThrows(bad, IllegalArgumentException.class,
                    () -> new DnssdService("x", "_http._tcp", 1, List.of(bad)));
        }
    }

    @Test
    public void aTextStringHoldsAtMost255Bytes() {
        // RFC 1035 section 3.3.14: one length byte per string.
        new DnssdService("x", "_http._tcp", 1, List.of("k=" + "v".repeat(253)));
        Assert.assertThrows(IllegalArgumentException.class,
                () -> new DnssdService("x", "_http._tcp", 1, List.of("k=" + "v".repeat(254))));
    }

    @Test
    public void theWholeTextRecordStaysUnder1300Bytes() {
        // Section 6.2: larger is NOT RECOMMENDED; it no longer fits one packet.
        // Six strings of 253 bytes, each with its length byte: 1518 bytes.
        List<String> big = List.of("a=" + "v".repeat(250), "b=" + "v".repeat(250),
                "c=" + "v".repeat(250), "d=" + "v".repeat(250), "e=" + "v".repeat(250),
                "f=" + "v".repeat(250));
        Assert.assertThrows(IllegalArgumentException.class,
                () -> new DnssdService("x", "_http._tcp", 1, big));
    }

    @Test
    public void theFullNameIsForPeople() {
        Assert.assertEquals("Lab Web._http._tcp.local", web("Lab Web").fullName());
    }

    @Test
    public void anEmptyTextRecordIsASingleZeroByte() {
        // Section 6.1: a TXT record may not be empty, and every service has one.
        Assert.assertArrayEquals(new byte[] {0},
                new DnssdService("x", "_http._tcp", 1, List.of()).textRdata());
    }

    @Test
    public void eachTextStringGetsALengthByte() {
        Assert.assertArrayEquals(new byte[] {6, 'p', 'a', 't', 'h', '=', '/', 6, 's', 'e', 'c',
            'u', 'r', 'e'},
                new DnssdService("x", "_http._tcp", 1, List.of("path=/", "secure")).textRdata());
    }

    @Test
    public void aRenamedInstanceGetsANumberInParentheses() {
        // RFC 6762 section 9's example: "Bob's Music (2)".
        DnssdService renamed = web("Lab Web").numbered(2);

        Assert.assertEquals("Lab Web (2)", renamed.instance());
        Assert.assertEquals("_http._tcp", renamed.serviceType());
        Assert.assertEquals(8080, renamed.port());
    }

    @Test
    public void aRenamedInstanceStaysWithin63BytesWithoutSplittingACharacter() {
        DnssdService renamed = web("é".repeat(31)).numbered(12);

        // "é" is two bytes: 29 of them and " (12)" make exactly 63.
        Assert.assertEquals("é".repeat(29) + " (12)", renamed.instance());
    }
}
