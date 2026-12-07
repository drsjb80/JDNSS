package edu.msudenver.cs.jdnss;

/**
 * The name "dig -x" asks about for an address: the IPv4 address's numbers
 * backwards under in-addr.arpa (RFC 1035 section 3.5), or the IPv6
 * address's 32 hex digits backwards under ip6.arpa (RFC 3596 section 2.5).
 */
final class ReverseNames {
    private ReverseNames() {
    }

    static String of(final String address) {
        if (address.contains(":")) {
            return ipv6(Utils.IPV6(address));
        }
        String[] parts = address.split("\\.");
        return parts[3] + "." + parts[2] + "." + parts[1] + "." + parts[0] + ".in-addr.arpa";
    }

    private static String ipv6(final byte[] address) {
        StringBuilder name = new StringBuilder();
        for (int i = address.length - 1; i >= 0; i--) {
            name.append(Integer.toHexString(address[i] & 0xf)).append('.');
            name.append(Integer.toHexString((address[i] >> 4) & 0xf)).append('.');
        }
        return name.append("ip6.arpa").toString();
    }
}
