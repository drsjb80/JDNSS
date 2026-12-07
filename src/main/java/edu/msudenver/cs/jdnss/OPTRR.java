package edu.msudenver.cs.jdnss;

import lombok.Getter;
import org.apache.logging.log4j.Logger;

import java.io.UnsupportedEncodingException;
import java.util.Arrays;

class OPTRR {
    private final static Logger logger = JDNSS.logger;

    private static final int ROOT_LABEL = 0x00;
    private static final int OPT_TYPE_CODE = 41;
    private static final int CLIENT_COOKIE_LENGTH = 8;
    private static final int COOKIE_OPTION_CODE = 10;
    // The largest UDP message we accept, as our OPT record tells clients.
    static final int OUR_UDP_PAYLOAD = 1232; // DNS Flag Day 2020
    private static final int DO_BIT = 0x8000;

    @Getter private boolean DNSSEC;
    @Getter private boolean cookie;
    @Getter private int payloadSize;
    private int type;
    @Getter private int rdLength;
    private byte extendedrcode; // extended RCODE of 0 indicates use of a regular RCODE
    private byte version;
    private int flags;
    private int optionCode;
    private int optionLength;
    private int cookieLength; // the COOKIE option's own length, whatever options follow it
    @Getter private byte[] clientCookie;
    @Getter private byte[] serverCookie;

    /*
    If a query message with more than one
   OPT RR is received, a FORMERR (RCODE=1) MUST be returned.

   If an OPT record is present in a received request, compliant
   responders MUST include an OPT record in their respective responses.


        constructs a new OPTRR from a query
     */
    OPTRR(byte[] bytes) {
        logger.traceEntry();
        assert bytes[0] == ROOT_LABEL;

        int location = 1;

        location = parseHeader(bytes, location);
        parseOptions(bytes, location);
    }

    /**
     * @throws IllegalArgumentException if an option runs past the end of
     *         the OPT record (the caller answers FORMERR)
     */
    private void parseOptions(final byte[] bytes, int location) {
        int total_length = location + rdLength;
        if (total_length > bytes.length) {
            throw new IllegalArgumentException("OPT RDATA runs past the record");
        }
        while (location < total_length) {
            location = parseOption(bytes, location, total_length);
        }
    }

    private int parseOption(final byte[] bytes, int location, final int end) {
        if (location + 4 > end) {
            throw new IllegalArgumentException("EDNS option header runs past the OPT record");
        }
        optionCode = Utils.addThem(bytes[location++], bytes[location++]);
        logger.trace(optionCode);

        optionLength = Utils.addThem(bytes[location++], bytes[location++]);
        logger.trace(optionLength);
        if (location + optionLength > end) {
            throw new IllegalArgumentException("EDNS option " + optionCode
                    + " runs past the OPT record");
        }

        // https://www.iana.org/assignments/dns-parameters/dns-parameters.xhtml#dns-parameters-11

        switch (optionCode) {
            case COOKIE_OPTION_CODE:
                return parseCookieOption(bytes, location);
            default:
                return location + optionLength;
        }
    }

    private int parseCookieOption(final byte[] bytes, int location) {
        cookie = true;
        cookieLength = optionLength;
        final int optionEnd = location + optionLength;
        clientCookie = Arrays.copyOfRange(bytes, location, location + CLIENT_COOKIE_LENGTH);
        location += CLIENT_COOKIE_LENGTH;

        if (optionLength > CLIENT_COOKIE_LENGTH) { // server cookie returned
            serverCookie = Arrays.copyOfRange(bytes, location, optionEnd);
        }

        return optionEnd;
    }

    private int parseHeader(byte[] bytes, int location) {
        type = Utils.addThem(bytes[location++], bytes[location++]);
        assert type == OPT_TYPE_CODE;

        payloadSize = Utils.addThem(bytes[location++], bytes[location++]);
        logger.trace(payloadSize);

        extendedrcode = bytes[location++];
        logger.trace(extendedrcode);

        version = bytes[location++]; // checked by isBadVersion, not asserted: it comes from the network

        flags = Utils.addThem(bytes[location++], bytes[location++]);

        DNSSEC = flags >> 15 == 1; // DNSSEC OK bit as defined by [RFC3225].
        logger.trace(DNSSEC);

        rdLength = Utils.addThem(bytes[location++], bytes[location++]);
        logger.trace(rdLength);
        return location;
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
        if (isCookie()) {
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
        if (isCookie() && serverCookie != null && !hasFormErr()) {
            options = Utils.combine(Utils.getTwoBytes(COOKIE_OPTION_CODE, 2),
                    Utils.getTwoBytes(clientCookie.length + serverCookie.length, 2));
            options = Utils.combine(options, Utils.combine(clientCookie, serverCookie));
        }

        byte[] a = {(byte) ROOT_LABEL};
        a = Utils.combine(a, Utils.getTwoBytes(OPT_TYPE_CODE, 2));
        a = Utils.combine(a, Utils.getTwoBytes(OUR_UDP_PAYLOAD, 2));
        a = Utils.combine(a, (byte) (reportBadVersion && isBadVersion() ? 1 : 0)); // extended RCODE
        a = Utils.combine(a, (byte) 0); // EDNS version
        a = Utils.combine(a, Utils.getTwoBytes(DNSSEC ? DO_BIT : 0, 2));
        a = Utils.combine(a, Utils.getTwoBytes(options.length, 2));
        return Utils.combine(a, options);
    }

    /*
     Modifies an OPTRR by creating a new server cookie
     from a valid client cookie
     adds this serverCookie to this OPTRR

     RFC 7873 section 5.2.3: a server that does not require cookies treats
     a wrong server cookie (say, one from before a restart) as if only the
     client cookie had been sent: answer normally and hand out a fresh
     cookie.  Reporting an error here would break every such client.
     */
    void createServerCookie(String clientIPaddress) throws UnsupportedEncodingException {
        ServerCookie sCookie = new ServerCookie(clientCookie, clientIPaddress);

        if (serverCookie != null && !Arrays.equals(sCookie.getBytes(), serverCookie)) {
            logger.debug("Replacing a server cookie we did not issue for {}", clientIPaddress);
        }

        this.serverCookie = sCookie.getBytes();
    }
}
