package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.util.List;

public class JDNSSmDNSTest {
    @Test
    public void localIsAddedToABareHostName() {
        Assert.assertEquals("lab3.local", JDNSSmDNS.localName("lab3"));
        Assert.assertEquals("lab3.local", JDNSSmDNS.localName("lab3.local"));
        Assert.assertEquals("Lab3.LOCAL", JDNSSmDNS.localName("Lab3.LOCAL"));
    }

    @Test
    public void ourOwnNetworkIsOnTheLink() {
        ClientAllowList onLink = JDNSSmDNS.onLink(List.of("192.168.1.50/24"));

        Assert.assertTrue(onLink.allows(IpLiteral.parse("192.168.1.7")));
        Assert.assertFalse(onLink.allows(IpLiteral.parse("192.168.2.7")));
        Assert.assertFalse(onLink.allows(IpLiteral.parse("203.0.113.9")));
    }

    @Test
    public void linkLocalAddressesAreAlwaysOnTheLink() {
        ClientAllowList onLink = JDNSSmDNS.onLink(List.of());

        Assert.assertTrue(onLink.allows(IpLiteral.parse("169.254.10.20")));
        Assert.assertTrue(onLink.allows(IpLiteral.parse("fe80::1234")));
        Assert.assertFalse(onLink.allows(IpLiteral.parse("2001:db8::1")));
    }

    /** The loopback interface (lo0 or lo): on every machine, and nothing leaves it. */
    static NetworkInterface loopback() throws Exception {
        return NetworkInterface.getByInetAddress(IpLiteral.parse("127.0.0.1"));
    }

    @Test
    public void theResponderAnswersWithTheInterfacesAddresses() throws Exception {
        MdnsResponder responder = JDNSSmDNS.responderFor(loopback(), "lab3");
        byte[] query = new WireBytes().header(0, 0, 1, 0, 0, 0)
                .name("lab3.local").u16(1).u16(1).toByteArray();

        MdnsResponder.Reply reply = responder.handle(query,
                new InetSocketAddress(IpLiteral.parse("127.0.0.1"), MdnsResponder.MDNS_PORT));

        DnsMessage message = DnsMessage.parse(reply.message());
        Assert.assertArrayEquals(new byte[] {127, 0, 0, 1}, message.answers().get(0).rdata());
    }

    @Test
    public void anInterfaceCanBeChosenByName() throws Exception {
        NetworkInterface loopback = loopback();

        Assert.assertEquals(loopback, JDNSSmDNS.chooseInterface(loopback.getName()));
    }

    @Test
    public void anUnknownInterfaceNameIsAnError() {
        Assert.assertThrows(IllegalArgumentException.class,
                () -> JDNSSmDNS.chooseInterface("no-such-interface0"));
    }

    @Test
    public void theDefaultInterfaceIsUpAndNotLoopback() throws Exception {
        // A machine with no network at all has nothing to choose.
        NetworkInterface chosen;
        try {
            chosen = JDNSSmDNS.chooseInterface("");
        } catch (IllegalArgumentException e) {
            org.junit.Assume.assumeNoException(e);
            return;
        }
        Assert.assertTrue(chosen.isUp());
        Assert.assertFalse(chosen.isLoopback());
        Assert.assertTrue(chosen.supportsMulticast());
    }
}
