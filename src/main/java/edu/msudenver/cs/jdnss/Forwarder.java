package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.security.SecureRandom;
import java.util.List;
import java.util.function.IntSupplier;

/**
 * Sends a client's question to configured upstream resolvers (such as
 * 9.9.9.9) and returns the first usable reply.
 *
 * A reply is believed only if it is a response to exactly our query: our
 * random ID, and the same name, type and class in its question section.
 * With the random source port chosen by the transport, a forger has to
 * guess about 32 bits to get a fake answer accepted.
 *
 * Immutable; SecureRandom is thread safe, so one Forwarder serves all threads.
 */
final class Forwarder implements Resolver {
    private static final Logger logger = JDNSS.logger;

    private static final int DEFAULT_PORT = 53;
    private static final int EDNS_UDP_PAYLOAD = 1232; // DNS Flag Day 2020
    private static final int TYPE_OPT = 41;
    private static final int RD_BIT = 0x0100;
    private static final int CD_BIT = 0x0010;
    private static final int DO_BIT = 0x8000;
    private static final int RCODE_NOERROR = 0;
    private static final int RCODE_NXDOMAIN = 3;

    private static final SecureRandom RANDOM = new SecureRandom();

    private final List<InetSocketAddress> servers;
    private final UpstreamTransport transport;
    private final IntSupplier queryIds;

    Forwarder(final List<InetSocketAddress> servers, final UpstreamTransport transport) {
        this(servers, transport, () -> RANDOM.nextInt(0x10000));
    }

    /** @param queryIds where query IDs come from; tests use a fixed value */
    Forwarder(final List<InetSocketAddress> servers, final UpstreamTransport transport,
              final IntSupplier queryIds) {
        if (servers.isEmpty()) {
            throw new IllegalArgumentException("at least one forwarder is required");
        }
        this.servers = List.copyOf(servers);
        this.transport = transport;
        this.queryIds = queryIds;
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
                DnsMessage reply = askOneServer(server, question, dnssecOk, checkingDisabled);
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

    private DnsMessage askOneServer(final InetSocketAddress server,
                                    final DnsMessage.Question question,
                                    final boolean dnssecOk, final boolean checkingDisabled)
            throws IOException, MalformedMessageException {
        int id = queryIds.getAsInt() & 0xffff;
        byte[] query = buildQuery(id, question, dnssecOk, checkingDisabled);

        byte[] reply = transport.exchangeUdp(query, server, bytes -> isReplyTo(bytes, id, question));
        DnsMessage parsed = DnsMessage.parse(reply);

        if (parsed.isTruncated()) {
            byte[] tcpReply = transport.exchangeTcp(query, server);
            if (!isReplyTo(tcpReply, id, question)) {
                throw new MalformedMessageException("TCP reply does not match our query");
            }
            parsed = DnsMessage.parse(tcpReply);
        }
        return parsed;
    }

    private static boolean isFinalAnswer(final DnsMessage reply) {
        return reply.rcode() == RCODE_NOERROR || reply.rcode() == RCODE_NXDOMAIN;
    }

    /** True only for a well-formed response to exactly the query we sent. */
    static boolean isReplyTo(final byte[] bytes, final int id, final DnsMessage.Question question) {
        DnsMessage reply;
        try {
            reply = DnsMessage.parse(bytes);
        } catch (MalformedMessageException e) {
            return false;
        }

        if (!reply.isResponse() || reply.id() != id || reply.opcode() != 0) {
            return false;
        }
        if (reply.questions().size() != 1) {
            return false;
        }

        DnsMessage.Question echoed = reply.questions().get(0);
        return echoed.type() == question.type()
                && echoed.qclass() == question.qclass()
                && WireNames.equalsIgnoreCase(echoed.name(), question.name());
    }

    /** A standard query: header, our one question, and an EDNS OPT record. */
    private static byte[] buildQuery(final int id, final DnsMessage.Question question,
                                     final boolean dnssecOk, final boolean checkingDisabled) {
        int flags = RD_BIT;
        if (checkingDisabled) {
            flags |= CD_BIT;
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DnsMessage.writeU16(out, id);
        DnsMessage.writeU16(out, flags);
        DnsMessage.writeU16(out, 1); // questions
        DnsMessage.writeU16(out, 0); // answers
        DnsMessage.writeU16(out, 0); // authorities
        DnsMessage.writeU16(out, 1); // additionals: the OPT record

        byte[] questionBytes = question.toBytes();
        out.write(questionBytes, 0, questionBytes.length);

        // OPT pseudo-record (RFC 6891): root name, type, payload size in the
        // class field, extended rcode/version/flags in the TTL field, no data.
        out.write(0);
        DnsMessage.writeU16(out, TYPE_OPT);
        DnsMessage.writeU16(out, EDNS_UDP_PAYLOAD);
        DnsMessage.writeU16(out, 0);
        DnsMessage.writeU16(out, dnssecOk ? DO_BIT : 0);
        DnsMessage.writeU16(out, 0);
        return out.toByteArray();
    }
}
