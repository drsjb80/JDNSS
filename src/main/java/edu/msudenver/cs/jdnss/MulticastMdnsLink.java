package edu.msudenver.cs.jdnss;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.StandardSocketOptions;
import java.util.Arrays;

/**
 * The real network: a socket on port 5353 that has joined one mDNS group
 * on one network interface, either IPv4's 224.0.0.251 or IPv6's FF02::FB
 * (RFC 6762 section 3).  A host on both opens one of each (section 20).
 */
final class MulticastMdnsLink implements MdnsLink, AutoCloseable {
    /** RFC 6762 section 3: the IPv4 mDNS group and port. */
    static final InetSocketAddress IPV4_GROUP =
            new InetSocketAddress(IpLiteral.parse("224.0.0.251"), MdnsResponder.MDNS_PORT);
    /** The IPv6 group: FF02::FB, "all mDNS hosts on this link". */
    static final InetSocketAddress IPV6_GROUP =
            new InetSocketAddress(IpLiteral.parse("ff02::fb"), MdnsResponder.MDNS_PORT);

    /** Section 17: an mDNS packet may be up to 9000 bytes, the size of a jumbo Ethernet frame. */
    private static final int MAX_PACKET = 9000;
    /**
     * Section 11: send with IP TTL (IPv6: hop limit) 255, so receivers can
     * tell the packet never left the link.
     */
    private static final int LINK_TTL = 255;

    private final MulticastSocket socket;
    private final InetSocketAddress group;

    private MulticastMdnsLink(final MulticastSocket socket, final InetSocketAddress group) {
        this.socket = socket;
        this.group = group;
    }

    /** Opens an IPv4 socket and joins 224.0.0.251 on networkInterface. */
    static MulticastMdnsLink openIpv4(final NetworkInterface networkInterface)
            throws IOException {
        return open(networkInterface, IPV4_GROUP,
                new InetSocketAddress(IpLiteral.parse("0.0.0.0"), MdnsResponder.MDNS_PORT));
    }

    /** Opens an IPv6 socket and joins FF02::FB on networkInterface. */
    static MulticastMdnsLink openIpv6(final NetworkInterface networkInterface)
            throws IOException {
        return open(networkInterface, IPV6_GROUP,
                new InetSocketAddress(IpLiteral.parse("::"), MdnsResponder.MDNS_PORT));
    }

    /**
     * Opens the socket and joins the group on networkInterface.
     *
     * Most machines already run an mDNS responder (mDNSResponder on macOS,
     * Avahi on Linux) on port 5353.  SO_REUSEADDR, and SO_REUSEPORT where
     * there is one, let us share the port with it: each multicast packet
     * is then delivered to both.
     */
    private static MulticastMdnsLink open(final NetworkInterface networkInterface,
                                          final InetSocketAddress group,
                                          final InetSocketAddress bindTo) throws IOException {
        MulticastSocket socket = new MulticastSocket(null);
        try {
            socket.setReuseAddress(true);
            if (socket.supportedOptions().contains(StandardSocketOptions.SO_REUSEPORT)) {
                socket.setOption(StandardSocketOptions.SO_REUSEPORT, true);
            }
            socket.bind(bindTo);
            socket.setNetworkInterface(networkInterface); // where our multicasts go out
            socket.setTimeToLive(LINK_TTL);
            socket.joinGroup(group, networkInterface);
        } catch (IOException e) {
            socket.close();
            throw e;
        }
        return new MulticastMdnsLink(socket, group);
    }

    /** True for the IPv6 link, false for the IPv4 one. */
    boolean isIpv6() {
        return IPV6_GROUP.equals(group);
    }

    @Override
    public Received receive() throws IOException {
        while (true) {
            DatagramPacket packet = new DatagramPacket(new byte[MAX_PACKET], MAX_PACKET);
            try {
                socket.receive(packet);
            } catch (SocketException e) {
                if (socket.isClosed()) {
                    return null;
                }
                throw e;
            }
            InetSocketAddress sender = (InetSocketAddress) packet.getSocketAddress();
            // Java's IPv6 sockets also receive IPv4 packets, and Linux hands
            // every socket on the port the packets of every group any socket
            // joined.  The IPv4 link gets those; taking them here too would
            // handle each one twice.
            boolean fromIpv6 = !(sender.getAddress() instanceof Inet4Address);
            if (fromIpv6 != isIpv6()) {
                continue;
            }
            byte[] data = Arrays.copyOf(packet.getData(), packet.getLength());
            return new Received(data, sender);
        }
    }

    @Override
    public void sendMulticast(final byte[] message) throws IOException {
        socket.send(new DatagramPacket(message, message.length, group));
    }

    @Override
    public void sendUnicast(final byte[] message, final InetSocketAddress to) throws IOException {
        socket.send(new DatagramPacket(message, message.length, to));
    }

    /** Stops the server: a receive() waiting for a packet returns null. */
    @Override
    public void close() {
        socket.close();
    }
}
