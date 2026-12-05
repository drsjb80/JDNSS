package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;

public class IpLiteralTest {

    @Test
    public void parsesDottedQuad() {
        InetAddress address = IpLiteral.parse("192.0.2.10");
        Assert.assertTrue(address instanceof Inet4Address);
        Assert.assertEquals("192.0.2.10", address.getHostAddress());
    }

    @Test
    public void parsesIpv6() {
        InetAddress address = IpLiteral.parse("2001:db8::1");
        Assert.assertTrue(address instanceof Inet6Address);
    }

    @Test
    public void parsesIpv6WithEmbeddedIpv4() {
        Assert.assertNotNull(IpLiteral.parse("::ffff:192.0.2.1"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsHostnameSoNoDnsLookupHappens() {
        IpLiteral.parse("localhost");
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsShortIpv4Forms() {
        IpLiteral.parse("127.1");
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsOctetAbove255() {
        IpLiteral.parse("192.0.2.256");
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsLeadingPlusOrSign() {
        IpLiteral.parse("+1.2.3.4");
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsIpv6ScopeId() {
        IpLiteral.parse("fe80::1%en0");
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsEmpty() {
        IpLiteral.parse("");
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsMalformedIpv6() {
        IpLiteral.parse("2001:db8:::1:");
    }
}
