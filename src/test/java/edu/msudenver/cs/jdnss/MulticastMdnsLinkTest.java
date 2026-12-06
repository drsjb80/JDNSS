package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Assume;
import org.junit.Test;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * The real socket, on the loopback interface so nothing leaves the
 * machine.  Skipped where loopback can't do multicast (as on many Linux
 * machines, whose "lo" lacks the MULTICAST flag).
 */
public class MulticastMdnsLinkTest {
    private static MulticastMdnsLink openOnLoopback() throws Exception {
        NetworkInterface loopback = JDNSSmDNSTest.loopback();
        Assume.assumeTrue("loopback can't multicast here", loopback.supportsMulticast());
        try {
            return MulticastMdnsLink.open(loopback);
        } catch (IOException e) {
            Assume.assumeNoException("can't join the mDNS group on loopback", e);
            return null;
        }
    }

    // Receiving isn't tested here: the machine's own mDNS responder
    // (mDNSResponder, Avahi) shares port 5353 with us and may take a
    // unicast meant for us.  scripts/mdns-live-check.sh covers it.

    // Test-level timeouts only turn a hang into a failure.
    @Test(timeout = 10000)
    public void aMulticastCanBeSent() throws Exception {
        try (MulticastMdnsLink link = openOnLoopback()) {
            link.sendMulticast(new byte[] {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0});
        }
    }

    @Test(timeout = 10000)
    public void aUnicastGoesToTheOneHostNamed() throws Exception {
        byte[] marker = "jdnss unicast test".getBytes(StandardCharsets.US_ASCII);
        try (MulticastMdnsLink link = openOnLoopback();
             DatagramSocket asker = new DatagramSocket(
                     new InetSocketAddress(IpLiteral.parse("127.0.0.1"), 0))) {
            link.sendUnicast(marker, (InetSocketAddress) asker.getLocalSocketAddress());

            DatagramPacket packet = new DatagramPacket(new byte[100], 100);
            asker.receive(packet);
            Assert.assertArrayEquals(marker,
                    Arrays.copyOf(packet.getData(), packet.getLength()));
        }
    }

    @Test(timeout = 10000)
    public void closingTheLinkEndsReceive() throws Exception {
        MulticastMdnsLink link = openOnLoopback();
        link.close();

        Assert.assertNull(link.receive());
    }
}
