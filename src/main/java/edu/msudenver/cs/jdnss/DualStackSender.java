package edu.msudenver.cs.jdnss;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetSocketAddress;

/**
 * Sends on IPv4 and IPv6 at once, for a host on both.
 *
 * RFC 6762 section 20 says IPv4 and IPv6 hosts on one Ethernet act as if
 * they were on two separate links, and that a host with both should take
 * part in both, like a host with two network cards.  Section 14 lets such
 * a host use one name and one set of records everywhere, which is what
 * JDNSSmDNS does: every multicast goes to both groups, so both links hear
 * the same thing at the same time.  A unicast goes out on the family of
 * the address it is for.
 *
 * Since both links always hear every multicast, MdnsOutbox's bookkeeping,
 * such as "this record was multicast less than a second ago", is true of
 * both, and needs no change.  One simplification: an answer another host
 * multicasts on one family stops ours on both (section 7.4), though hosts
 * on only the other family didn't hear it.  They will ask again.
 *
 * Thread safe if its senders are: it has no state of its own.
 */
final class DualStackSender implements MdnsSender {
    private final MdnsSender ipv4;
    private final MdnsSender ipv6;

    /**
     * @param ipv4 sends to 224.0.0.251, or null if the interface has no IPv4 address
     * @param ipv6 sends to FF02::FB, or null if the interface has no IPv6 address
     */
    DualStackSender(final MdnsSender ipv4, final MdnsSender ipv6) {
        if (ipv4 == null && ipv6 == null) {
            throw new IllegalArgumentException("need IPv4, IPv6 or both");
        }
        this.ipv4 = ipv4;
        this.ipv6 = ipv6;
    }

    /**
     * Sends on both families.  If one fails, the other is still tried, and
     * the first failure is then reported.
     */
    @Override
    public void sendMulticast(final byte[] message) throws IOException {
        IOException failure = null;
        for (MdnsSender sender : new MdnsSender[] {ipv4, ipv6}) {
            if (sender == null) {
                continue;
            }
            try {
                sender.sendMulticast(message);
            } catch (IOException e) {
                if (failure == null) {
                    failure = e;
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    @Override
    public void sendUnicast(final byte[] message, final InetSocketAddress to) throws IOException {
        MdnsSender sender = to.getAddress() instanceof Inet4Address ? ipv4 : ipv6;
        if (sender == null) {
            throw new IOException("no link for " + to.getAddress().getHostAddress());
        }
        sender.sendUnicast(message, to);
    }
}
