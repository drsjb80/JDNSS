package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Logger;

import java.io.UnsupportedEncodingException;
import java.util.HexFormat;

/**
 * The OPT pseudo-record of a request (EDNS, RFC 6891): what the client
 * can take and asked for.  Made by parse(); withServerCookie() makes the
 * copy our reply sends back.
 *
 * @param payloadSize the largest UDP message the client can take
 * @param version the EDNS version asked for; we speak only 0
 * @param dnssecOk the DO bit (RFC 3225): send DNSSEC records too
 * @param hasCookie whether a COOKIE option (RFC 7873) was sent
 * @param cookieLength that option's length, checked by hasFormErr()
 * @param clientCookie the client's 8-byte cookie, in hex; null for none
 * @param serverCookie a server cookie, in hex; null for none
 */
record OPTRR(int payloadSize, int version, boolean dnssecOk, boolean hasCookie,
             int cookieLength, String clientCookie, String serverCookie) {
    private final static Logger logger = JDNSS.logger;

    private static final int ROOT_LABEL = 0x00;
    private static final int OPT_TYPE_CODE = 41;
    private static final int CLIENT_COOKIE_LENGTH = 8;
    private static final int COOKIE_OPTION_CODE = 10;
    // The largest UDP message we accept, as our OPT record tells clients.
    static final int OUR_UDP_PAYLOAD = 1232; // DNS Flag Day 2020
    private static final int DO_BIT = 0x8000;
    // The fixed part after the root name: type, size, rcode, version, flags, length.
    private static final int FIXED_LENGTH = 10;

    /*
    If a query message with more than one
   OPT RR is received, a FORMERR (RCODE=1) MUST be returned.

   If an OPT record is present in a received request, compliant
   responders MUST include an OPT record in their respective responses.
     */

    /**
     * Reads an OPT record from a request, starting at its root name.
     *
     * @throws IllegalArgumentException if the record or an option runs
     *         past its end (the caller answers FORMERR)
     */
    static OPTRR parse(final byte[] bytes) {
        logger.traceEntry();
        assert bytes[0] == ROOT_LABEL;
        if (bytes.length < 1 + FIXED_LENGTH) {
            throw new IllegalArgumentException("OPT record is too short");
        }

        int location = 1;
        final int type = Utils.addThem(bytes[location++], bytes[location++]);
        assert type == OPT_TYPE_CODE;

        final int payloadSize = Utils.addThem(bytes[location++], bytes[location++]);
        location++; // the extended RCODE, which has no meaning in a request
        final int version = bytes[location++]; // checked by isBadVersion: it comes from the network
        final int flags = Utils.addThem(bytes[location++], bytes[location++]);
        final boolean dnssecOk = (flags & DO_BIT) != 0; // RFC 3225
        final int rdLength = Utils.addThem(bytes[location++], bytes[location++]);

        final int end = location + rdLength;
        if (end > bytes.length) {
            throw new IllegalArgumentException("OPT RDATA runs past the record");
        }

        // Each option is a code, a length and that many bytes.  Only COOKIE
        // is read; others are ignored, as RFC 6891 section 6.1.2 says.
        // https://www.iana.org/assignments/dns-parameters/dns-parameters.xhtml#dns-parameters-11
        boolean hasCookie = false;
        int cookieLength = 0;
        String clientCookie = null;
        String serverCookie = null;
        while (location < end) {
            if (location + 4 > end) {
                throw new IllegalArgumentException("EDNS option header runs past the OPT record");
            }
            final int optionCode = Utils.addThem(bytes[location++], bytes[location++]);
            final int optionLength = Utils.addThem(bytes[location++], bytes[location++]);
            if (location + optionLength > end) {
                throw new IllegalArgumentException("EDNS option " + optionCode
                        + " runs past the OPT record");
            }

            if (COOKIE_OPTION_CODE == optionCode) {
                hasCookie = true;
                cookieLength = optionLength;
                final int clientEnd = location + Math.min(optionLength, CLIENT_COOKIE_LENGTH);
                clientCookie = hex(bytes, location, clientEnd);
                if (optionLength > CLIENT_COOKIE_LENGTH) { // a server cookie came back
                    serverCookie = hex(bytes, clientEnd, location + optionLength);
                }
            }
            location += optionLength;
        }

        return new OPTRR(payloadSize, version, dnssecOk, hasCookie, cookieLength,
                clientCookie, serverCookie);
    }

    private static String hex(final byte[] bytes, final int from, final int to) {
        return HexFormat.of().formatHex(bytes, from, to);
    }

    /*
      If the COOKIE option is too short to contain a Client Cookie, then
      FORMERR is generated.  If the COOKIE option is longer than that
      required to hold a COOKIE option with just a Client Cookie (8 bytes)
      but is shorter than the minimum COOKIE option with both a
      Client Cookie and a Server Cookie (16 bytes), then FORMERR is
      generated.  If the COOKIE option is longer than the maximum valid
      COOKIE option (40 bytes), then FORMERR is generated.
    */
    boolean hasFormErr(){
        if (hasCookie) {
            return cookieLength < 8
                    || (cookieLength > 8 && cookieLength < 16)
                    || cookieLength > 40;
        } else {
            return false;
        }
    }

    /**
     * RFC 6891 section 6.1.3: we speak EDNS version 0 only, and must answer
     * a higher version with BADVERS.
     */
    boolean isBadVersion() {
        return version != 0;
    }

    /**
     * The OPT record for our reply.  It is built fresh rather than copied
     * from the request: flags we don't know must be zero in a reply (RFC
     * 6891 section 6.1.4), options we don't know are ignored rather than
     * echoed (section 6.1.2), and the UDP size is ours, not the client's.
     * The DO bit is copied back, as RFC 3225 requires.  For a request with
     * the wrong EDNS version, the extended RCODE says BADVERS: 16 is 1 in
     * these upper bits with 0 in the header.
     */
    byte[] getBytes() {
        return getBytes(true);
    }

    /** As above; without BADVERS when the reply already reports another error. */
    byte[] getBytes(final boolean reportBadVersion) {
        byte[] options = new byte[0];
        // A malformed cookie is the error being reported: not sent back.
        if (hasCookie && serverCookie != null && !hasFormErr()) {
            final byte[] cookies = HexFormat.of().parseHex(clientCookie + serverCookie);
            options = Utils.combine(Utils.getTwoBytes(COOKIE_OPTION_CODE, 2),
                    Utils.getTwoBytes(cookies.length, 2));
            options = Utils.combine(options, cookies);
        }

        byte[] a = {(byte) ROOT_LABEL};
        a = Utils.combine(a, Utils.getTwoBytes(OPT_TYPE_CODE, 2));
        a = Utils.combine(a, Utils.getTwoBytes(OUR_UDP_PAYLOAD, 2));
        a = Utils.combine(a, (byte) (reportBadVersion && isBadVersion() ? 1 : 0)); // extended RCODE
        a = Utils.combine(a, (byte) 0); // EDNS version
        a = Utils.combine(a, Utils.getTwoBytes(dnssecOk ? DO_BIT : 0, 2));
        a = Utils.combine(a, Utils.getTwoBytes(options.length, 2));
        return Utils.combine(a, options);
    }

    /**
     * This record with our server cookie for the client's cookie, made
     * from it and the client's address, for the reply to send back.
     *
     * RFC 7873 section 5.2.3: a server that does not require cookies treats
     * a wrong server cookie (say, one from before a restart) as if only the
     * client cookie had been sent: answer normally and hand out a fresh
     * cookie.  Reporting an error here would break every such client.
     */
    OPTRR withServerCookie(final String clientIPaddress) throws UnsupportedEncodingException {
        final ServerCookie ours = new ServerCookie(HexFormat.of().parseHex(clientCookie),
                clientIPaddress);
        final String ourCookie = HexFormat.of().formatHex(ours.getBytes());

        if (serverCookie != null && !serverCookie.equals(ourCookie)) {
            logger.debug("Replacing a server cookie we did not issue for {}", clientIPaddress);
        }
        return new OPTRR(payloadSize, version, dnssecOk, hasCookie, cookieLength,
                clientCookie, ourCookie);
    }
}
