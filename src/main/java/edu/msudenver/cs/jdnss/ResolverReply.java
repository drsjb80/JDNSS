package edu.msudenver.cs.jdnss;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;

/**
 * Builds the bytes of the resolver's reply to a client.
 *
 * Upstream records are re-encoded from parsed, decompressed WireRecords
 * rather than copied as raw bytes, and the upstream server's own OPT record
 * is dropped.  The client gets our OPT record (if it sent one) instead, so
 * nothing the client sent, and nothing EDNS-specific from upstream, is
 * passed through unchecked.
 */
final class ResolverReply {
    private static final int TYPE_OPT = 41;
    private static final int COOKIE_OPTION = 10;

    private static final int CLASSIC_UDP_LIMIT = 512;
    private static final int EDNS_UDP_LIMIT = 1232; // DNS Flag Day 2020

    private static final int QR_BIT = 0x8000;
    private static final int OPCODE_BITS = 0x7800;
    private static final int TC_BIT = 0x0200;
    private static final int RD_BIT = 0x0100;
    private static final int RA_BIT = 0x0080;
    private static final int CD_BIT = 0x0010;
    private static final int DO_BIT = 0x8000;

    private ResolverReply() {
        throw new UnsupportedOperationException("Utility class");
    }

    /** A reply carrying upstream's records, truncated (TC) if it is too big for UDP. */
    static byte[] answer(final DnsMessage request, final Query query, final DnsMessage upstream,
                         final boolean udp) {
        List<DnsMessage.WireRecord> additionals = withoutOpt(upstream.additionals());
        byte[] full = build(request, query, upstream.rcode(), false,
                upstream.answers(), upstream.authorities(), additionals);

        if (udp && full.length > udpLimit(query)) {
            // Too big: send just the header, question and OPT with TC set,
            // and the client will retry over TCP (RFC 2181 section 9).
            return build(request, query, upstream.rcode(), true,
                    Collections.emptyList(), Collections.emptyList(), Collections.emptyList());
        }
        return full;
    }

    /** A reply with no records, such as REFUSED or SERVFAIL. */
    static byte[] error(final DnsMessage request, final Query query, final int rcode) {
        return build(request, query, rcode, false,
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList());
    }

    /**
     * For a request we could not parse: only the header, with the client's
     * ID so it can match our reply to its query.
     */
    static byte[] headerOnly(final byte[] rawRequest, final int rcode) {
        int requestFlags = ((rawRequest[2] & 0xff) << 8) | (rawRequest[3] & 0xff);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(rawRequest[0]);
        out.write(rawRequest[1]);
        DnsMessage.writeU16(out, replyFlags(requestFlags, rcode, false));
        for (int i = 0; i < 4; i++) {
            DnsMessage.writeU16(out, 0); // all four section counts
        }
        return out.toByteArray();
    }

    private static byte[] build(final DnsMessage request, final Query query, final int rcode,
                                final boolean truncated,
                                final List<DnsMessage.WireRecord> answers,
                                final List<DnsMessage.WireRecord> authorities,
                                final List<DnsMessage.WireRecord> additionals) {
        // Echo the question only when there was exactly one; anything else
        // was already a format error.
        List<DnsMessage.Question> questions = request.questions().size() == 1
                ? request.questions() : Collections.emptyList();
        byte[] opt = buildOpt(query, rcode);
        int additionalCount = additionals.size() + (opt == null ? 0 : 1);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DnsMessage.writeU16(out, request.id());
        DnsMessage.writeU16(out, replyFlags(request.flags(), rcode, truncated));
        DnsMessage.writeU16(out, questions.size());
        DnsMessage.writeU16(out, answers.size());
        DnsMessage.writeU16(out, authorities.size());
        DnsMessage.writeU16(out, additionalCount);

        for (DnsMessage.Question question : questions) {
            write(out, question.toBytes());
        }
        writeRecords(out, answers);
        writeRecords(out, authorities);
        writeRecords(out, additionals);
        if (opt != null) {
            write(out, opt);
        }
        return out.toByteArray();
    }

    /**
     * QR and RA set; opcode, RD and CD copied from the request; AA and AD
     * clear because we are neither authoritative nor validating.
     */
    private static int replyFlags(final int requestFlags, final int rcode, final boolean truncated) {
        int flags = QR_BIT | RA_BIT | (requestFlags & (OPCODE_BITS | RD_BIT | CD_BIT)) | (rcode & 0xf);
        if (truncated) {
            flags |= TC_BIT;
        }
        return flags;
    }

    /**
     * Our OPT record, or null if the client did not use EDNS.  Its
     * extended-RCODE byte holds the bits of rcode above the header's four
     * (so BADVERS, 16, is 1 here and 0 in the header).
     */
    private static byte[] buildOpt(final Query query, final int rcode) {
        OPTRR clientOpt = query.getOptrr();
        if (clientOpt == null) {
            return null;
        }

        byte[] options = cookieOption(clientOpt);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0);                                   // root name
        DnsMessage.writeU16(out, TYPE_OPT);
        DnsMessage.writeU16(out, EDNS_UDP_LIMIT);       // our UDP payload size
        out.write((rcode >> 4) & 0xff);                 // extended rcode
        out.write(0);                                   // EDNS version 0
        DnsMessage.writeU16(out, clientOpt.dnssecOk() ? DO_BIT : 0);
        DnsMessage.writeU16(out, options.length);
        write(out, options);
        return out.toByteArray();
    }

    /**
     * The COOKIE option (RFC 7873) with the client's cookie and our server
     * cookie.  None for a malformed cookie: we never made a server cookie
     * for it, and sending back what the client sent would make our FORMERR
     * reply malformed too.
     */
    private static byte[] cookieOption(final OPTRR clientOpt) {
        if (!clientOpt.hasCookie() || clientOpt.hasFormErr() || clientOpt.serverCookie() == null) {
            return new byte[0];
        }
        byte[] client = HexFormat.of().parseHex(clientOpt.clientCookie());
        byte[] server = HexFormat.of().parseHex(clientOpt.serverCookie());

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DnsMessage.writeU16(out, COOKIE_OPTION);
        DnsMessage.writeU16(out, client.length + server.length);
        write(out, client);
        write(out, server);
        return out.toByteArray();
    }

    /**
     * Largest UDP reply the client can take: 512 bytes without EDNS
     * (RFC 1035), otherwise what it offered, capped at 1232 to avoid IP
     * fragmentation, and never below 512 (RFC 6891 section 6.2.5).
     */
    private static int udpLimit(final Query query) {
        OPTRR clientOpt = query.getOptrr();
        if (clientOpt == null) {
            return CLASSIC_UDP_LIMIT;
        }
        int offered = clientOpt.payloadSize();
        return Math.max(CLASSIC_UDP_LIMIT, Math.min(offered, EDNS_UDP_LIMIT));
    }

    private static List<DnsMessage.WireRecord> withoutOpt(final List<DnsMessage.WireRecord> records) {
        List<DnsMessage.WireRecord> kept = new ArrayList<>();
        for (DnsMessage.WireRecord record : records) {
            if (record.type() != TYPE_OPT) {
                kept.add(record);
            }
        }
        return kept;
    }

    private static void writeRecords(final ByteArrayOutputStream out,
                                     final List<DnsMessage.WireRecord> records) {
        for (DnsMessage.WireRecord record : records) {
            write(out, record.toBytes());
        }
    }

    private static void write(final ByteArrayOutputStream out, final byte[] bytes) {
        out.write(bytes, 0, bytes.length);
    }
}
