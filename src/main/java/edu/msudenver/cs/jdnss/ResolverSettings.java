package edu.msudenver.cs.jdnss;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;

/**
 * The resolver's validated, immutable configuration.
 *
 * Defaults are deliberately closed: listen on loopback only and answer
 * loopback clients only.  There is no default forwarder, because choosing
 * who sees all of your DNS queries is a privacy decision for whoever runs
 * the resolver; without one, the resolver asks the authoritative servers
 * itself, starting at the root.
 *
 * @param listeners             "UDP@127.0.0.1@53" style bindings
 * @param forwarders            upstream resolvers, tried in order; empty to
 *                              resolve iteratively from the root
 * @param allowList             the clients the resolver will answer
 * @param maxConcurrent         the most lookups in flight at once
 * @param upstreamTimeoutMillis how long to wait for each upstream server
 * @param cacheSize             the most answers cached; 0 for no cache
 */
record ResolverSettings(List<String> listeners, List<InetSocketAddress> forwarders,
                        ClientAllowList allowList, int maxConcurrent,
                        int upstreamTimeoutMillis, int cacheSize) {

    private static final String[] DEFAULT_LISTENERS = {"UDP@127.0.0.1@53", "TCP@127.0.0.1@53"};
    private static final String[] DEFAULT_ALLOW = {"127.0.0.0/8", "::1/128"};

    ResolverSettings {
        listeners = List.copyOf(listeners);
        forwarders = List.copyOf(forwarders);
    }

    /** @throws IllegalArgumentException with a message naming the bad option */
    static ResolverSettings from(final ResolverArgs args) {
        // No forwarders: resolve iteratively, starting at the root servers.
        List<InetSocketAddress> forwarders = new ArrayList<>();
        if (args.forwarders != null) {
            for (String forwarder : splitAll(args.forwarders, "--forwarders")) {
                forwarders.add(Forwarder.parseServer(forwarder));
            }
        }

        String[] listenerValues = args.IPaddresses == null ? DEFAULT_LISTENERS : args.IPaddresses;
        List<String> listeners = splitAll(listenerValues, "--IPaddresses");
        for (String listener : listeners) {
            checkListener(listener);
        }

        String[] allowValues = args.allow == null ? DEFAULT_ALLOW : args.allow;
        ClientAllowList allowList = new ClientAllowList(
                splitAll(allowValues, "--allow").toArray(new String[0]));

        requirePositive(args.maxConcurrent, "--maxConcurrent");
        requirePositive(args.upstreamTimeout, "--upstreamTimeout");
        if (args.cacheSize < 0) {
            throw new IllegalArgumentException("--cacheSize must be 0 (no cache) or more");
        }

        return new ResolverSettings(listeners, forwarders, allowList,
                args.maxConcurrent, args.upstreamTimeout, args.cacheSize);
    }

    /** Each value may itself be a comma-separated list. */
    private static List<String> splitAll(final String[] values, final String option) {
        List<String> items = new ArrayList<>();
        for (String value : values) {
            for (String item : value.split(",", -1)) {
                String trimmed = item.trim();
                if (trimmed.isEmpty()) {
                    throw new IllegalArgumentException("Empty entry in " + option);
                }
                items.add(trimmed);
            }
        }
        return items;
    }

    /**
     * "PROTOCOL@address@port".  The resolver serves plain UDP and TCP only;
     * the address must be an IP literal so binding never needs a lookup.
     */
    private static void checkListener(final String listener) {
        String[] parts = listener.split("@", -1);
        if (parts.length != 3) {
            throw new IllegalArgumentException(
                    "--IPaddresses entries look like UDP@127.0.0.1@53, not " + listener);
        }
        if (!"UDP".equals(parts[0]) && !"TCP".equals(parts[0])) {
            throw new IllegalArgumentException("The resolver listens on UDP and TCP only, not "
                    + parts[0] + " (in " + listener + ")");
        }
        IpLiteral.parse(parts[1]);
        checkPort(parts[2], listener);
    }

    private static void checkPort(final String text, final String listener) {
        try {
            int port = Integer.parseInt(text);
            if (port >= 1 && port <= 65535) {
                return;
            }
        } catch (NumberFormatException e) {
            // fall through to the error below
        }
        throw new IllegalArgumentException("Bad port in " + listener);
    }

    private static void requirePositive(final int value, final String option) {
        if (value < 1) {
            throw new IllegalArgumentException(option + " must be at least 1");
        }
    }
}
