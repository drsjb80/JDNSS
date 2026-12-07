package edu.msudenver.cs.jdnss;

/**
 * The start of a zone's authority (RFC 1035 section 3.3.13): its main
 * name server, who to contact, the serial number, timers for secondary
 * servers, and how long a "no" may be cached.
 */
record SOARR(String name, String server, String contact, int serial, int refresh,
             int retry, int expire, int minimum, int ttl) implements RR {
    /**
     * The SOA for the authority section of a negative answer ("no such
     * name", or no records of the type asked for).  RFC 2308 section 3:
     * that answer may be remembered for the lesser of the SOA's own TTL and
     * its minimum field, and the SOA goes out with that TTL to say so.
     */
    byte[] getNegativeAnswerBytes(final String question) {
        return getBytesWithTtl(question, getNegativeTtl());
    }

    /**
     * How long a "no" may be cached (RFC 2308 section 5): the lesser of the
     * SOA's own TTL and its minimum field.  The SOA in a negative answer, and
     * its signatures, go out with this TTL.
     */
    int getNegativeTtl() {
        return Math.min(ttl, minimum);
    }

    @Override
    public RRCode type() {
        return RRCode.SOA;
    }

    @Override
    public byte[] getBytes() {
        byte[] a = DnsNameCodec.convertString(server);
        a = Utils.combine(a, DnsNameCodec.convertString(contact));
        a = Utils.combine(a, Utils.getBytes(serial));
        a = Utils.combine(a, Utils.getBytes(refresh));
        a = Utils.combine(a, Utils.getBytes(retry));
        a = Utils.combine(a, Utils.getBytes(expire));
        a = Utils.combine(a, Utils.getBytes(minimum));
        return a;
    }
}
