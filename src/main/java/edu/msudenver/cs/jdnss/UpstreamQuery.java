package edu.msudenver.cs.jdnss;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.security.SecureRandom;
import java.util.function.IntSupplier;

/**
 * Asks one upstream server one question and returns its parsed reply.
 * Shared by Forwarder (which asks recursive resolvers, RD set) and
 * IterativeResolver (which asks authoritative servers, RD clear).
 *
 * A reply is believed only if it is a response to exactly our query: our
 * random ID, and the same name, type and class in its question section.
 * With the random source port chosen by the transport, a forger has to
 * guess about 32 bits to get a fake answer accepted.
 *
 * Immutable; SecureRandom is thread safe, so one instance serves all threads.
 */
final class UpstreamQuery {
    private static final int EDNS_UDP_PAYLOAD = 1232; // DNS Flag Day 2020
    private static final int TYPE_OPT = 41;
    private static final int RD_BIT = 0x0100;
    private static final int CD_BIT = 0x0010;
    private static final int DO_BIT = 0x8000;

    private static final SecureRandom RANDOM = new SecureRandom();

    private final UpstreamTransport transport;
    private final IntSupplier queryIds;

    UpstreamQuery(final UpstreamTransport transport) {
        this(transport, () -> RANDOM.nextInt(0x10000));
    }

    /** @param queryIds where query IDs come from; tests use a fixed value */
    UpstreamQuery(final UpstreamTransport transport, final IntSupplier queryIds) {
        this.transport = transport;
        this.queryIds = queryIds;
    }

    /**
     * Sends the question over UDP, retrying over TCP if the reply is
     * truncated.
     *
     * @param recursionDesired set RD: true when asking a recursive resolver
     * @param dnssecOk         set the EDNS DO bit, asking for DNSSEC records
     * @param checkingDisabled set CD: the client will validate for itself
     */
    DnsMessage ask(final InetSocketAddress server, final DnsMessage.Question question,
                   final boolean recursionDesired, final boolean dnssecOk,
                   final boolean checkingDisabled)
            throws IOException, MalformedMessageException {
        int id = queryIds.getAsInt() & 0xffff;
        int flags = (recursionDesired ? RD_BIT : 0) | (checkingDisabled ? CD_BIT : 0);
        byte[] query = buildQuery(id, flags, question, dnssecOk);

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
    private static byte[] buildQuery(final int id, final int flags,
                                     final DnsMessage.Question question, final boolean dnssecOk) {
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
