package edu.msudenver.cs.jdnss;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.StandardSocketOptions;
import java.util.Arrays;

/**
 * The real network: a socket on port 5353 that has joined the mDNS group
 * 224.0.0.251 on one network interface.  IPv4 only for now.
 */
final class MulticastMdnsLink implements MdnsLink, AutoCloseable {
    /** RFC 6762 section 3: the IPv4 mDNS group and port. */
    static final InetSocketAddress GROUP =
            new InetSocketAddress(IpLiteral.parse("224.0.0.251"), MdnsResponder.MDNS_PORT);

    /** Section 17: an mDNS packet may be up to 9000 bytes, the size of a jumbo Ethernet frame. */
    private static final int MAX_PACKET = 9000;
    /** Section 11: send with IP TTL 255, so receivers can tell the packet never left the link. */
    private static final int LINK_TTL = 255;

    private final MulticastSocket socket;

    private MulticastMdnsLink(final MulticastSocket socket) {
        this.socket = socket;
    }

    /**
     * Opens the socket and joins the group on networkInterface.
     *
     * Most machines already run an mDNS responder (mDNSResponder on macOS,
     * Avahi on Linux) on port 5353.  SO_REUSEADDR, and SO_REUSEPORT where
     * there is one, let us share the port with it: each multicast packet
     * is then delivered to both.
     */
    static MulticastMdnsLink open(final NetworkInterface networkInterface) throws IOException {
        MulticastSocket socket = new MulticastSocket(null);
        try {
            socket.setReuseAddress(true);
            if (socket.supportedOptions().contains(StandardSocketOptions.SO_REUSEPORT)) {
                socket.setOption(StandardSocketOptions.SO_REUSEPORT, true);
            }
            socket.bind(new InetSocketAddress(MdnsResponder.MDNS_PORT));
            socket.setNetworkInterface(networkInterface); // where our multicasts go out
            socket.setTimeToLive(LINK_TTL);
            socket.joinGroup(GROUP, networkInterface);
        } catch (IOException e) {
            socket.close();
            throw e;
        }
        return new MulticastMdnsLink(socket);
    }

    @Override
    public Received receive() throws IOException {
        DatagramPacket packet = new DatagramPacket(new byte[MAX_PACKET], MAX_PACKET);
        try {
            socket.receive(packet);
        } catch (SocketException e) {
            if (socket.isClosed()) {
                return null;
            }
            throw e;
        }
        byte[] data = Arrays.copyOf(packet.getData(), packet.getLength());
        return new Received(data, (InetSocketAddress) packet.getSocketAddress());
    }

    @Override
    public void sendMulticast(final byte[] message) throws IOException {
        socket.send(new DatagramPacket(message, message.length, GROUP));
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
