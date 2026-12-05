package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.net.InetAddress;

public class ClientAllowListTest {

    private static InetAddress ip(final String literal) {
        return IpLiteral.parse(literal);
    }

    @Test
    public void matchesAddressInsideIpv4Prefix() {
        ClientAllowList list = new ClientAllowList(new String[] {"10.0.0.0/8"});
        Assert.assertTrue(list.allows(ip("10.1.2.3")));
        Assert.assertFalse(list.allows(ip("11.0.0.1")));
    }

    @Test
    public void handlesPrefixThatIsNotAByteBoundary() {
        ClientAllowList list = new ClientAllowList(new String[] {"192.0.2.64/26"});
        Assert.assertFalse(list.allows(ip("192.0.2.63")));
        Assert.assertTrue(list.allows(ip("192.0.2.64")));
        Assert.assertTrue(list.allows(ip("192.0.2.127")));
        Assert.assertFalse(list.allows(ip("192.0.2.128")));
    }

    @Test
    public void bareAddressMeansThatOneHost() {
        ClientAllowList list = new ClientAllowList(new String[] {"192.0.2.1"});
        Assert.assertTrue(list.allows(ip("192.0.2.1")));
        Assert.assertFalse(list.allows(ip("192.0.2.2")));
    }

    @Test
    public void matchesIpv6Prefix() {
        ClientAllowList list = new ClientAllowList(new String[] {"2001:db8::/32"});
        Assert.assertTrue(list.allows(ip("2001:db8:ffff::1")));
        Assert.assertFalse(list.allows(ip("2001:db9::1")));
    }

    @Test
    public void ipv4RuleDoesNotMatchIpv6Client() {
        ClientAllowList list = new ClientAllowList(new String[] {"0.0.0.0/0"});
        Assert.assertTrue(list.allows(ip("203.0.113.9")));
        Assert.assertFalse(list.allows(ip("2001:db8::1")));
    }

    @Test
    public void anyOfSeveralRulesCanMatch() {
        ClientAllowList list = new ClientAllowList(new String[] {"127.0.0.0/8", "::1/128"});
        Assert.assertTrue(list.allows(ip("127.0.0.1")));
        Assert.assertTrue(list.allows(ip("::1")));
        Assert.assertFalse(list.allows(ip("192.0.2.1")));
    }

    @Test
    public void emptyListAllowsNobody() {
        Assert.assertFalse(new ClientAllowList(new String[0]).allows(ip("127.0.0.1")));
    }

    @Test
    public void nullClientIsNotAllowed() {
        Assert.assertFalse(new ClientAllowList(new String[] {"0.0.0.0/0"}).allows(null));
    }

    @Test
    public void reportsWhenEveryoneIsAllowed() {
        Assert.assertTrue(new ClientAllowList(new String[] {"0.0.0.0/0"}).allowsEveryone());
        Assert.assertTrue(new ClientAllowList(new String[] {"::/0"}).allowsEveryone());
        Assert.assertFalse(new ClientAllowList(new String[] {"10.0.0.0/8"}).allowsEveryone());
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsPrefixLongerThanAddress() {
        new ClientAllowList(new String[] {"10.0.0.0/33"});
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsNegativePrefix() {
        new ClientAllowList(new String[] {"10.0.0.0/-1"});
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsNonNumericPrefix() {
        new ClientAllowList(new String[] {"10.0.0.0/eight"});
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsHostnameRule() {
        new ClientAllowList(new String[] {"example.com/32"});
    }

    @Test
    public void callerCannotChangeRulesAfterConstruction() {
        String[] rules = {"10.0.0.0/8"};
        ClientAllowList list = new ClientAllowList(rules);
        rules[0] = "0.0.0.0/0";
        Assert.assertFalse(list.allows(ip("192.0.2.1")));
    }
}
