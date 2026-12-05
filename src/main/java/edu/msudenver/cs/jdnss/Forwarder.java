package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.function.IntSupplier;

/**
 * Sends a client's question to configured upstream resolvers (such as
 * 9.9.9.9) and returns the first usable reply.  UpstreamQuery does the
 * sending and checks that each reply really answers our query.
 *
 * Immutable, so one Forwarder serves all threads.
 */
final class Forwarder implements Resolver {
    private static final Logger logger = JDNSS.logger;

    private static final int DEFAULT_PORT = 53;
    private static final int RCODE_NOERROR = 0;
    private static final int RCODE_NXDOMAIN = 3;

    private final List<InetSocketAddress> servers;
    private final UpstreamQuery upstream;

    Forwarder(final List<InetSocketAddress> servers, final UpstreamTransport transport) {
        this(servers, new UpstreamQuery(transport));
    }

    /** @param queryIds where query IDs come from; tests use a fixed value */
    Forwarder(final List<InetSocketAddress> servers, final UpstreamTransport transport,
              final IntSupplier queryIds) {
        this(servers, new UpstreamQuery(transport, queryIds));
    }

    private Forwarder(final List<InetSocketAddress> servers, final UpstreamQuery upstream) {
        if (servers.isEmpty()) {
            throw new IllegalArgumentException("at least one forwarder is required");
        }
        this.servers = List.copyOf(servers);
        this.upstream = upstream;
    }

    /**
     * Parses "9.9.9.9" or "2620:fe::fe@53".  Only IP literals are accepted:
     * looking up a forwarder's name would need a resolver we don't have yet.
     */
    static InetSocketAddress parseServer(final String text) {
        String address = text;
        int port = DEFAULT_PORT;

        int at = text.lastIndexOf('@');
        if (at >= 0) {
            address = text.substring(0, at);
            port = parsePort(text.substring(at + 1), text);
        }

        return new InetSocketAddress(IpLiteral.parse(address), port);
    }

    private static int parsePort(final String text, final String whole) {
        try {
            int port = Integer.parseInt(text);
            if (port >= 1 && port <= 65535) {
                return port;
            }
        } catch (NumberFormatException e) {
            // fall through to the error below
        }
        throw new IllegalArgumentException("Bad port in " + whole);
    }

    /**
     * Asks each server in order until one gives NOERROR or NXDOMAIN.
     *
     * @param dnssecOk         the client asked for DNSSEC records (EDNS DO bit)
     * @param checkingDisabled the client set CD and will validate itself
     */
    @Override
    public DnsMessage resolve(final DnsMessage.Question question, final boolean dnssecOk,
                              final boolean checkingDisabled) throws UpstreamFailureException {
        String name = WireNames.toText(question.name());

        for (InetSocketAddress server : servers) {
            try {
                DnsMessage reply = upstream.ask(server, question, true, dnssecOk, checkingDisabled);
                if (isFinalAnswer(reply)) {
                    return reply;
                }
                logger.info("{} answered {} with rcode {}; trying the next forwarder",
                        server, name, reply.rcode());
            } catch (IOException | MalformedMessageException e) {
                logger.info("No usable reply from {} for {}: {}", server, name, e.getMessage());
            }
        }

        throw new UpstreamFailureException("no forwarder answered " + name);
    }

    private static boolean isFinalAnswer(final DnsMessage reply) {
        return reply.rcode() == RCODE_NOERROR || reply.rcode() == RCODE_NXDOMAIN;
    }
}
