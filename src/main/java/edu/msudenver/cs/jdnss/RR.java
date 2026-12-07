package edu.msudenver.cs.jdnss;

/*
**                                        1  1  1  1  1  1
**          0  1  2  3  4  5  6  7  8  9  0  1  2  3  4  5
**        +--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
**        |                                               |
**        /                                               /
**        /                      NAME                     /
**        |                                               |
**        +--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
**        |                      TYPE                     |
**        +--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
**        |                     CLASS                     |
**        +--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
**        |                      TTL                      |
**        |                                               |
**        +--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
**        |                   length                    |
**        +--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--|
**        /                     RDATA                     /
**        /                                               /
**        +--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+--+
*/

/**
 * A resource record: a name, its type, how long it may be cached, and
 * the type's own data (RFC 1035 section 4.1.3).  Every record is IN class.
 *
 * Each type is a Java record, so its constructor, accessors, equals,
 * hashCode and toString come from the language.  Sealed, so a switch over
 * the types can be checked for missing ones.
 */
sealed interface RR permits QRR, ARR, AAAARR, NSRR, CNAMERR, PTRRR, SOARR, MXRR, HINFORR,
        TXTRR, SRVRR, CAARR, TLSARR, DNSKEYRR, DSRR, RRSIG, NSECRR, NSEC3RR, NSEC3PARAMRR {
    /**
     * A record whose TTL wasn't given, as a database row may leave it out:
     * it goes out with the zone's minimum.  Zero is a TTL like any other,
     * meaning "don't cache" (RFC 2181 section 8).
     */
    int NO_TTL = -1;

    /** The Internet class, the only one served. */
    int CLASS_IN = 1;

    String name();

    RRCode type();

    int ttl();

    /** The record's own data, RDATA, as it goes on the wire. */
    byte[] getBytes();

    /**
     * The name this record points to: an NS record's server, a CNAME's
     * canonical name, a PTR's host, a mail server or a service's host.
     * Their addresses may go in a reply's additional section.
     */
    default String pointsTo() {
        return switch (this) {
            case NSRR ns -> ns.nameserver();
            case CNAMERR cname -> cname.canonical();
            case PTRRR ptr -> ptr.host();
            case MXRR mx -> mx.host();
            case SRVRR srv -> srv.target();
            default -> throw new UnsupportedOperationException(
                    type() + " records don't point to a name");
        };
    }

    /**
     * The whole record as it goes on the wire, owned by the name asked
     * about, with the zone's minimum TTL if the record has none of its own.
     */
    default byte[] getBytes(final String question, final int TTLminimum) {
        return getBytesWithTtl(question, ttl() == NO_TTL ? TTLminimum : ttl());
    }

    /** The record as it goes on the wire, with the given TTL. */
    default byte[] getBytesWithTtl(final String question, final int minttl) {
        final byte[] name = DnsNameCodec.convertString(question);
        final byte[] rdata = getBytes();
        final int rdatalen = rdata.length;
        final int count = name.length + 2 + 2 + 4 + 2 + rdatalen;
        final byte[] a = new byte[count];
        System.arraycopy(name, 0, a, 0, name.length);

        int where = name.length;

        a[where++] = Utils.getByte(type().getCode(), 2);
        a[where++] = Utils.getByte(type().getCode(), 1);
        a[where++] = Utils.getByte(CLASS_IN, 2);
        a[where++] = Utils.getByte(CLASS_IN, 1);
        a[where++] = Utils.getByte(minttl, 4);
        a[where++] = Utils.getByte(minttl, 3);
        a[where++] = Utils.getByte(minttl, 2);
        a[where++] = Utils.getByte(minttl, 1);
        a[where++] = Utils.getByte(rdatalen, 2);
        a[where++] = Utils.getByte(rdatalen, 1);
        System.arraycopy(rdata, 0, a, where, rdata.length);

        return a;
    }
}
