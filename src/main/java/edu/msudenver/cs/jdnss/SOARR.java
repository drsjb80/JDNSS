package edu.msudenver.cs.jdnss;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

@ToString
@EqualsAndHashCode(callSuper = true)
class SOARR extends RR {
    private final String domain;
    private final String server;
    private final String contact;
    private final int serial;
    private final int refresh;
    private final int retry;
    private final int expire;
    @Getter private final int minimum;

    SOARR(final String domain, final String server, final String contact,
          final int serial, final int refresh, final int retry, final int expire,
          final int minimum, int ttl) {
        super(domain, RRCode.SOA, ttl);

        this.domain = domain;
        this.server = server;
        this.contact = contact;
        this.serial = serial;
        this.refresh = refresh;
        this.retry = retry;
        this.expire = expire;
        this.minimum = minimum;
    }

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
        return Math.min(getTtl(), minimum);
    }

    @Override
    protected byte[] getBytes() {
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
