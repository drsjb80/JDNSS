package edu.msudenver.cs.jdnss;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

import java.util.Set;

@ToString
@EqualsAndHashCode(callSuper = true)
class NSECRR extends BaseRR {
    @Getter
    private final String nextDomainName;
    private final Set<RRCode> resourceRecords;

    NSECRR(final String domain, final int ttl, final String nextDomainName,
           final Set<RRCode> resourceRecords) {
        super(domain, RRCode.NSEC, ttl);

        this.nextDomainName = nextDomainName;
        this.resourceRecords = resourceRecords;
    }

    /** The next name, then the types this name has (RFC 4034 section 4.1). */
    @Override
    public byte[] getBytes() {
        return Utils.combine(DnsNameCodec.convertString(nextDomainName),
                TypeBitMaps.encode(resourceRecords));
    }
}
