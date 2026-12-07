package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

/** The helpers RecordExamplesTest uses to write replies the way dig does. */
public class DigFormatTest {
    @Test
    public void ipv6IsWrittenTheWayRfc5952Says() {
        Assert.assertEquals("2001:db8::1", DigFormat.ipv6(Utils.IPV6("2001:0db8:0:0:0:0:0:1")));
        Assert.assertEquals("2001:db8:0:1::5", DigFormat.ipv6(Utils.IPV6("2001:db8:0:1:0:0:0:5")));
        Assert.assertEquals("::", DigFormat.ipv6(Utils.IPV6("::")));
        Assert.assertEquals("::1", DigFormat.ipv6(Utils.IPV6("::1")));
        Assert.assertEquals("fe80::", DigFormat.ipv6(Utils.IPV6("fe80::")));
        Assert.assertEquals("a single zero group isn't shortened",
                "2001:db8:0:1:1:1:1:1", DigFormat.ipv6(Utils.IPV6("2001:db8:0:1:1:1:1:1")));
        Assert.assertEquals("the first of two equal runs",
                "2001::1:0:0:1:1", DigFormat.ipv6(Utils.IPV6("2001:0:0:1:0:0:1:1")));
        Assert.assertEquals("the longer of two runs",
                "2001:0:1::1", DigFormat.ipv6(Utils.IPV6("2001:0:1:0:0:0:0:1")));
    }

    @Test
    public void namesEndInADot() {
        Assert.assertEquals("www.example.com.",
                DigFormat.name(DnsNameCodec.convertString("www.example.com")));
    }

    @Test
    public void reverseNamesAreTheAddressBackwards() {
        Assert.assertEquals("1.2.0.192.in-addr.arpa", ReverseNames.of("192.0.2.1"));
        Assert.assertEquals("1.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.8.b.d.0.1.0.0.2.ip6.arpa",
                ReverseNames.of("2001:db8::1"));
    }
}
