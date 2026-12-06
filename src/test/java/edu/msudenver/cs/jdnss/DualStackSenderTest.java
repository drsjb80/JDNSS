package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;

/** Sending on IPv4 and IPv6 at once (RFC 6762 section 20). */
public class DualStackSenderTest {
    private static final byte[] MESSAGE = {1, 2, 3};
    private static final InetSocketAddress IPV4_ASKER =
            new InetSocketAddress(IpLiteral.parse("192.168.1.7"), 5353);
    private static final InetSocketAddress IPV6_ASKER =
            new InetSocketAddress(IpLiteral.parse("fe80::7"), 5353);

    private final FakeMdnsLink ipv4 = new FakeMdnsLink();
    private final FakeMdnsLink ipv6 = new FakeMdnsLink();
    private final DualStackSender both = new DualStackSender(ipv4, ipv6);

    @Test
    public void aMulticastGoesToBothFamilies() throws Exception {
        both.sendMulticast(MESSAGE);

        Assert.assertEquals(1, ipv4.multicasts.size());
        Assert.assertEquals(1, ipv6.multicasts.size());
    }

    @Test
    public void aUnicastGoesOutOnTheAskersFamily() throws Exception {
        both.sendUnicast(MESSAGE, IPV4_ASKER);
        both.sendUnicast(MESSAGE, IPV6_ASKER);

        Assert.assertEquals(List.of(IPV4_ASKER), ipv4.unicastsTo);
        Assert.assertEquals(List.of(IPV6_ASKER), ipv6.unicastsTo);
    }

    @Test
    public void anIpv4OnlyHostSendsOnIpv4Only() throws Exception {
        new DualStackSender(ipv4, null).sendMulticast(MESSAGE);

        Assert.assertEquals(1, ipv4.multicasts.size());
    }

    @Test
    public void anIpv6OnlyHostSendsOnIpv6Only() throws Exception {
        new DualStackSender(null, ipv6).sendMulticast(MESSAGE);

        Assert.assertEquals(1, ipv6.multicasts.size());
    }

    @Test
    public void aUnicastWithNoLinkForItsFamilyFails() {
        DualStackSender ipv4Only = new DualStackSender(ipv4, null);

        Assert.assertThrows(IOException.class, () -> ipv4Only.sendUnicast(MESSAGE, IPV6_ASKER));
    }

    @Test
    public void oneFamilyFailingDoesNotStopTheOther() {
        ipv4.broken = true;

        Assert.assertThrows(IOException.class, () -> both.sendMulticast(MESSAGE));
        Assert.assertEquals("IPv6 still sent", 1, ipv6.multicasts.size());
    }

    @Test
    public void thereMustBeAtLeastOneFamily() {
        Assert.assertThrows(IllegalArgumentException.class, () -> new DualStackSender(null, null));
    }
}
