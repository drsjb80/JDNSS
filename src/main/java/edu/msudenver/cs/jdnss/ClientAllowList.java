package edu.msudenver.cs.jdnss;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The clients the resolver will answer, as CIDR prefixes such as
 * "10.0.0.0/8" or "::1/128".  A resolver that answers anyone (an "open
 * resolver") gets abused for DDoS amplification, so the resolver refuses
 * every client that does not match a rule here.
 *
 * Immutable and therefore safe to share between threads.
 */
final class ClientAllowList {

    /** One prefix: the network address bytes and how many leading bits must match. */
    private record Rule(byte[] network, int prefixLength) {
        Rule {
            network = network.clone();
        }

        boolean matches(final byte[] address) {
            if (address.length != network.length) {
                return false; // IPv4 rules never match IPv6 clients and vice versa
            }

            int fullBytes = prefixLength / 8;
            for (int i = 0; i < fullBytes; i++) {
                if (address[i] != network[i]) {
                    return false;
                }
            }

            int remainingBits = prefixLength % 8;
            if (remainingBits == 0) {
                return true;
            }
            int mask = (0xff << (8 - remainingBits)) & 0xff;
            return (address[fullBytes] & mask) == (network[fullBytes] & mask);
        }
    }

    private final List<Rule> rules;

    ClientAllowList(final String[] cidrs) {
        List<Rule> parsed = new ArrayList<>();
        for (String cidr : cidrs) {
            parsed.add(parseRule(cidr.trim()));
        }
        this.rules = Collections.unmodifiableList(parsed);
    }

    private static Rule parseRule(final String cidr) {
        String[] parts = cidr.split("/", -1);
        if (parts.length > 2) {
            throw new IllegalArgumentException("Bad CIDR: " + cidr);
        }

        byte[] network = IpLiteral.parse(parts[0]).getAddress();
        int maximum = network.length * 8;
        int prefixLength = maximum;

        if (parts.length == 2) {
            prefixLength = parsePrefixLength(parts[1], cidr);
        }
        if (prefixLength < 0 || prefixLength > maximum) {
            throw new IllegalArgumentException("Bad prefix length in " + cidr);
        }

        return new Rule(network, prefixLength);
    }

    private static int parsePrefixLength(final String text, final String cidr) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Bad prefix length in " + cidr, e);
        }
    }

    boolean allows(final InetAddress client) {
        if (client == null) {
            return false;
        }
        byte[] address = client.getAddress();
        for (Rule rule : rules) {
            if (rule.matches(address)) {
                return true;
            }
        }
        return false;
    }

    /** True if some rule is 0.0.0.0/0 or ::/0, i.e. this is an open resolver. */
    boolean allowsEveryone() {
        for (Rule rule : rules) {
            if (rule.prefixLength() == 0) {
                return true;
            }
        }
        return false;
    }
}
