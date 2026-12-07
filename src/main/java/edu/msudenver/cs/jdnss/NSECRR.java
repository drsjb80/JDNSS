package edu.msudenver.cs.jdnss;

import java.util.Set;

/**
 * The next name in the zone, in canonical order, and the types this name
 * has (RFC 4034 section 4): a name between the two isn't there.
 */
record NSECRR(String name, int ttl, String nextDomainName, Set<RRCode> types) implements RR {
    @Override
    public RRCode type() {
        return RRCode.NSEC;
    }

    /** The next name, then the types this name has (RFC 4034 section 4.1). */
    @Override
    public byte[] getBytes() {
        return Utils.combine(DnsNameCodec.convertString(nextDomainName),
                TypeBitMaps.encode(types));
    }
}
